"""FastAPI application entrypoint providing SSE recommendation streaming endpoint"""

from __future__ import annotations

import asyncio
import hmac
import json
import logging
import time
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.responses import StreamingResponse

from .agent import RecommendationAgent
from .llm import LlmGenerator
from .logging_utils import bind_request_id, configure_logging, join_values
from .models import AgentRequest, KnowledgeUnavailable, RecommendationOutput
from .retrieval.search import QdrantRetriever
from .settings import Settings, load_settings
from .weather import QWeatherClient

logger = logging.getLogger(__name__)


def build_default_agent(settings: Settings) -> RecommendationAgent:
    """Build the production recommendation agent from settings

    Args:
        settings: Process settings; model and QWeather credentials are required

    Returns:
        Configured RecommendationAgent instance

    Raises:
        RuntimeError: If the model API key, the QWeather API host, or both QWeather
            authentication methods are not configured
    """
    if not settings.llm_api_key:
        raise RuntimeError("OMITLESS_LLM_API_KEY is not configured")
    weather = QWeatherClient(settings=settings)
    if not weather.host:
        raise RuntimeError("OMITLESS_QWEATHER_API_HOST is not configured")
    if weather.auth_mode is None:
        missing = [
            name for name, value in (
                ("OMITLESS_QWEATHER_PROJECT_ID", weather.project_id),
                ("OMITLESS_QWEATHER_KEY_ID", weather.key_id),
                ("OMITLESS_QWEATHER_PRIVATE_KEY or OMITLESS_QWEATHER_PRIVATE_KEY_FILE",
                 weather.private_key),
            ) if not value
        ]
        raise RuntimeError(
            f"QWeather credentials are not configured: set {', '.join(missing)} for JWT, "
            "or OMITLESS_QWEATHER_API_KEY"
        )
    logger.info("和风天气认证方式 authMode=%s", weather.auth_mode)
    return RecommendationAgent(
        weather,
        QdrantRetriever(settings=settings),
        LlmGenerator(settings=settings),
    )


def create_app(
    agent: RecommendationAgent | None = None,
    settings: Settings | None = None,
) -> FastAPI:
    """Create and configure the FastAPI web application

    Uvicorn calls it without arguments through `--factory`, so configuration errors surface
    at server startup instead of at import time

    Args:
        agent: Optional custom RecommendationAgent to inject into app state
        settings: Optional settings override. Defaults to loading from environment

    Returns:
        Configured FastAPI application instance with lifespan resource cleanup

    Raises:
        RuntimeError: If the internal service token is not configured
    """
    configure_logging()
    settings = settings or load_settings()
    if not settings.internal_service_token:
        raise RuntimeError("OMITLESS_INTERNAL_SERVICE_TOKEN is not configured")

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        context = app.state.agent.context
        # 知识卡有误或 Qdrant 连不上时拒绝启动，而不是让每个航空和铁路请求失败
        # 知识卡或集合结构变了，先重建集合再接收请求
        await context.retriever.ensure_ready()
        await context.weather.start()
        try:
            yield
        finally:
            await context.weather.aclose()
            context.retriever.close()

    app = FastAPI(
        title="Omitless Agent",
        version="0.1.0",
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )
    app.state.agent = agent or build_default_agent(settings)
    app.state.service_token = settings.internal_service_token

    @app.get("/health")
    async def health() -> dict[str, str]:
        """Health check probe endpoint"""
        return {"status": "UP"}

    @app.post("/internal/v1/recommendations/stream")
    async def recommendations(
        request: Request,
        authorization: str | None = Header(default=None),
    ) -> StreamingResponse:
        """Stream progress updates and final packing plan via Server-Sent Events (SSE)

        Args:
            request: Raw incoming HTTP request
            authorization: Bearer token header for service-to-service authentication

        Returns:
            StreamingResponse with text/event-stream content

        Raises:
            HTTPException: If authentication fails or payload is invalid
        """
        expected = f"Bearer {app.state.service_token}"
        if authorization is None or not hmac.compare_digest(authorization, expected):
            # 多半是两边的 OMITLESS_INTERNAL_SERVICE_TOKEN 不一致，Java 那边只看得到 HTTP 401
            reason = "MISSING" if authorization is None else "MISMATCH"
            logger.warning("内部令牌校验失败 reason=%s", reason)
            raise HTTPException(status_code=401, detail="invalid internal service token")
        try:
            body = AgentRequest.model_validate(await request.json())
        except Exception as error:
            logger.warning("请求校验失败 errorType=%s", type(error).__name__)
            raise HTTPException(
                status_code=400,
                detail="invalid recommendation request",
            ) from error

        received = time.perf_counter()

        async def events() -> AsyncIterator[str]:
            queue: asyncio.Queue[tuple[str, dict[str, Any]] | None] = asyncio.Queue()

            def send(event: str, data: dict[str, Any]) -> None:
                queue.put_nowait((event, {"requestId": str(body.request_id), **data}))

            async def run_agent() -> None:
                # 每个请求一个任务，图里各节点的任务继承这里的上下文
                bind_request_id(body.request_id)
                logger.info("Agent 收到请求 transportation=%s", body.transportation)
                outcome = "FAILED"
                item_count: int | str = "-"
                degradation_codes = "-"
                try:
                    async for update in app.state.agent.stream(body):
                        if isinstance(update, RecommendationOutput):
                            item_count = len(update.items)
                            degradation_codes = join_values(update.degradation_codes)
                            send("result", {"plan": update.model_dump(by_alias=True, mode="json")})
                        else:
                            send("progress", dict(update))
                    outcome = "SUCCESS"
                except KnowledgeUnavailable as error:
                    outcome = "KNOWLEDGE_UNAVAILABLE"
                    send("error", {
                        "code": error.code,
                        "message": (
                            "暂时取不到官方运输规则，为避免给出无依据的提醒，"
                            "本次未生成，请稍后重试"
                        ),
                        "retryable": True,
                    })
                except asyncio.CancelledError:
                    outcome = "CANCELLED"
                    raise
                except Exception as error:
                    logger.error("生成处理失败", exc_info=error)
                    send("error", {
                        "code": "GENERATION_FAILED",
                        "message": "暂时无法生成，请稍后重试",
                        "retryable": True,
                    })
                finally:
                    logger.info(
                        "Agent 任务结束 outcome=%s durationMs=%d itemCount=%s degradationCodes=%s",
                        outcome, (time.perf_counter() - received) * 1000,
                        item_count, degradation_codes,
                    )
                    queue.put_nowait(None)

            task = asyncio.create_task(run_agent())
            watcher = asyncio.create_task(_cancel_on_disconnect(request, task))
            try:
                while (entry := await queue.get()) is not None:
                    event, data = entry
                    yield f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"
            finally:
                watcher.cancel()
                # 调用方断开时直接取消运行图的任务，仍在执行的节点随之取消，不会再调用模型
                task.cancel()

        return StreamingResponse(
            events(),
            media_type="text/event-stream",
            headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
        )

    return app


async def _cancel_on_disconnect(request: Request, task: asyncio.Task[None]) -> None:
    """Cancel the generation task once the caller disconnects"""
    while not task.done():
        if await request.is_disconnected():
            task.cancel()
            return
        await asyncio.sleep(0.25)
