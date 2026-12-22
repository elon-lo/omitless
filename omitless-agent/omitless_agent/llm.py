"""Generation through any OpenAI-compatible chat completions endpoint in JSON mode"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from functools import lru_cache
from pathlib import Path
from string import Template

import httpx
import openai
from langchain_core.messages import BaseMessage, HumanMessage, SystemMessage
from langchain_openai.chat_models.base import BaseChatOpenAI
from pydantic import SecretStr, ValidationError

from .logging_utils import log_stage
from .models import (
    AgentRequest,
    Generation,
    KnowledgeChunk,
    ModelOutput,
    OutputTruncated,
    WeatherContext,
)
from .settings import Settings, load_settings

logger = logging.getLogger(__name__)


PROMPTS_DIR = Path(__file__).parent / "prompts"
SYSTEM_PROMPT_FILE = PROMPTS_DIR / "system_prompt.md"
USER_PROMPT_FILE = PROMPTS_DIR / "user_prompt.json.template"
# 修复提示最多列出的字段错误数，太多会挤占提示词
MAX_SCHEMA_ERRORS = 5


@lru_cache(maxsize=1)
def _system_prompt() -> str:
    """Build the system prompt from external Markdown specification"""
    if not SYSTEM_PROMPT_FILE.is_file():
        raise FileNotFoundError(f"System prompt file not found at {SYSTEM_PROMPT_FILE}")
    return SYSTEM_PROMPT_FILE.read_text(encoding="utf-8").strip()


def _user_prompt(
    request: AgentRequest,
    weather: WeatherContext | None,
    chunks: list[KnowledgeChunk],
    repair: str | None,
) -> str:
    """Render the user prompt template, re-read on every call

    Raises:
        FileNotFoundError: If the template file is missing
        KeyError: If the template uses an unknown placeholder
        json.JSONDecodeError: If the rendered prompt is not valid JSON
    """
    values = {
        "departure_city": request.departure_city.name,
        "destination_city": request.destination_city.name,
        "start_date": request.start_date.isoformat(),
        "travel_days": request.travel_days,
        "transportation": request.transportation,
        "airline": request.airline,
        "baggage_mode": request.baggage_mode,
        "trip_purpose": request.trip_purpose,
        "accommodation": request.accommodation,
        "adult_count": request.adult_count,
        "child_count": request.child_count,
        "infant_count": request.infant_count,
        "elderly_count": request.elderly_count,
        "activity_tags": request.activity_tags,
        "special_needs": request.special_needs,
        "note": request.note,
        "weather": weather.model_dump(by_alias=True, mode="json") if weather else None,
        "knowledge": [
            {
                "sourceId": chunk.source_id,
                "title": chunk.title,
                "content": chunk.content,
                "sourceUrl": chunk.source_url,
                "authority": chunk.authority,
                "transportation": chunk.transportation,
                "carrierCode": chunk.carrier_code,
                "section": chunk.section,
                "article": chunk.article,
                "page": chunk.page,
                "documentVersion": chunk.document_version,
                "effectiveFrom": chunk.effective_from,
                "effectiveTo": chunk.effective_to,
                "topics": chunk.topics,
            }
            for chunk in chunks
        ],
        "repair": repair,
    }
    # 先序列化再替换, 避免用户文本中的引号或换行破坏 JSON 模板
    user = Template(USER_PROMPT_FILE.read_text(encoding="utf-8").strip()).substitute(
        {name: json.dumps(value, ensure_ascii=False) for name, value in values.items()}
    )
    json.loads(user)
    return user


class LlmGenerator:
    """Generates packing plans through one chat model instance shared by the process"""

    def __init__(
        self,
        settings: Settings | None = None,
        http_client: httpx.AsyncClient | None = None,
    ) -> None:
        """Build the chat model once so every request reuses its connection pool

        Args:
            settings: Optional settings override. Defaults to loading from environment
            http_client: Optional HTTP client, used by tests to stub the API
        """
        settings = settings or load_settings()
        self.model = settings.llm_model
        self.max_tokens = settings.llm_max_tokens
        self.timeout = settings.llm_timeout
        # 用 BaseChatOpenAI 而不是 ChatOpenAI：后者把 max_tokens 改名为 max_completion_tokens 发送，
        # 多数兼容端点只认 max_tokens，改名后输出上限会被静默忽略
        self._chat = BaseChatOpenAI(
            model=settings.llm_model,
            api_key=SecretStr(settings.llm_api_key),
            base_url=settings.llm_base_url,
            temperature=0.2,
            max_tokens=settings.llm_max_tokens,
            timeout=settings.llm_timeout,
            # 失败交给图里的一次修复，SDK 自动重试会在同一时间预算内重复排队
            max_retries=0,
            # 流式返回：Cloudflare 等 CDN 回源超时（约 100 秒）只看多久没收到数据，
            # 非流式要等整段 JSON 生成完才有第一个字节，推理模型配长输出时会被掐断返回 504；
            # 非官方地址默认不带 usage，需显式打开
            streaming=True,
            stream_usage=True,
            model_kwargs={"response_format": {"type": "json_object"}},
            extra_body=settings.llm_extra_body or None,
            http_async_client=http_client,
        )

    async def generate(
        self,
        request: AgentRequest,
        weather: WeatherContext | None,
        chunks: list[KnowledgeChunk],
        repair: str | None = None,
    ) -> Generation:
        """Call the model and validate its JSON against ModelOutput

        Args:
            request: The agent recommendation request
            weather: Weather context if available
            chunks: Official compliance rules and knowledge chunks
            repair: Optional previous validation error message for self-repair

        Returns:
            Parsed model fields with token usage and duration

        Raises:
            OutputTruncated: If the reply hit max_tokens
            RuntimeError: If the reply is empty or does not match ModelOutput, including
                system fields the model must not write
            asyncio.TimeoutError: If the call exceeds the total time budget
        """
        messages = self._messages(request, weather, chunks, repair)
        started = time.perf_counter()
        with log_stage(
            logger, "模型请求", model=self.model, repairCount=int(repair is not None),
        ) as summary:
            try:
                # 部分端点（如 DeepSeek）排队时持续返回空行保活，流式下分片也会陆续到达，
                # HTTP 读超时只限制两次读取的间隔，单次总时长在这里限制
                reply = await asyncio.wait_for(self._chat.ainvoke(messages), timeout=self.timeout)
            except openai.LengthFinishReasonError as error:
                # JSON 模式下 SDK 遇到 finish_reason=length 直接抛出，流式在流结束解析最终结果时抛出
                # 上限不变时修复也会被截断，所以不进入修复
                raise OutputTruncated(
                    f"模型输出达到 max_tokens={self.max_tokens} 上限被截断"
                ) from error
            usage = reply.usage_metadata or {}
            summary["inputTokens"] = usage.get("input_tokens")
            summary["outputTokens"] = usage.get("output_tokens")
        duration_ms = int((time.perf_counter() - started) * 1000)

        content = reply.content if isinstance(reply.content, str) else ""
        if not content:
            raise RuntimeError("Model returned an empty response")
        try:
            output = ModelOutput.model_validate_json(strip_code_fence(content))
        except ValidationError as error:
            # 错误原因会作为修复提示发回模型，写明字段才修得对
            raise RuntimeError(
                f"Model response does not match recommendation schema: {schema_errors(error)}"
            ) from error
        return Generation(
            output=output,
            model=self.model,
            input_tokens=usage.get("input_tokens"),
            output_tokens=usage.get("output_tokens"),
            duration_ms=duration_ms,
        )

    def _messages(
        self,
        request: AgentRequest,
        weather: WeatherContext | None,
        chunks: list[KnowledgeChunk],
        repair: str | None,
    ) -> list[BaseMessage]:
        """System and user messages of one call; the ablation evaluation swaps in its prompt"""
        return [
            SystemMessage(_system_prompt()),
            HumanMessage(_user_prompt(request, weather, chunks, repair)),
        ]


def schema_errors(error: ValidationError) -> str:
    """Name the fields that broke the output schema and why, at most MAX_SCHEMA_ERRORS"""
    reasons = []
    for detail in error.errors()[:MAX_SCHEMA_ERRORS]:
        path = "".join(
            f"[{part}]" if isinstance(part, int) else f".{part}" for part in detail["loc"]
        ).lstrip(".") or "输出"
        kind = detail["type"]
        if kind == "literal_error":
            reason = f"取值 {str(detail['input'])[:40]!r} 不在允许的取值中"
        elif kind == "string_too_long":
            reason = f"超过 {detail['ctx']['max_length']} 字"
        elif kind == "extra_forbidden":
            reason = "不是模型可以输出的字段"
        elif kind == "missing":
            reason = "缺少必填字段"
        else:
            reason = detail["msg"]
        reasons.append(f"{path} {reason}")
    if len(error.errors()) > MAX_SCHEMA_ERRORS:
        reasons.append(f"另有 {len(error.errors()) - MAX_SCHEMA_ERRORS} 处")
    return "；".join(reasons)


def strip_code_fence(value: str) -> str:
    """Remove Markdown code fences from LLM output"""
    value = value.strip()
    if value.startswith("```"):
        value = value.split("\n", 1)[1] if "\n" in value else value
        value = value.rsplit("```", 1)[0]
    return value.strip()
