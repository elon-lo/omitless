import asyncio
import json
import logging
import re
import subprocess
import sys
from types import SimpleNamespace
from uuid import uuid4

import httpx
import pytest
from test_agent import chunk, request
from test_llm import EMPTY_PLAN, StubApi, completion

from fake_providers import FakeGenerator, FakeRetriever, FakeWeather
from omitless_agent.agent import RecommendationAgent
from omitless_agent.api import create_app
from omitless_agent.llm import LlmGenerator
from omitless_agent.logging_utils import log_stage
from omitless_agent.settings import Settings


class BrokenGenerator:
    async def generate(self, *_args, **_kwargs):
        raise RuntimeError("model reply broken")


async def post(app, payload, token="token"):
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test",
    ) as client:
        response = await client.post(
            "/internal/v1/recommendations/stream",
            json=payload.model_dump(by_alias=True, mode="json"),
            headers={"Authorization": f"Bearer {token}"},
        )
    assert response.status_code == 200
    return [
        (block.split("\n")[0].removeprefix("event: "), json.loads(block.split("\n")[1][6:]))
        for block in response.text.strip().split("\n\n")
    ]


@pytest.mark.asyncio
@pytest.mark.parametrize("case,expected", [
    ("normal", ("result", [])),
    ("weather", ("result", ["WEATHER_UNAVAILABLE"])),

    ("empty", ("error", "KNOWLEDGE_UNAVAILABLE")),
    ("failure", ("error", "GENERATION_FAILED")),
])
async def test_api_streams_progress_then_one_terminal_event(case, expected):
    agent = RecommendationAgent(
        FakeWeather(failures_before_success=2 if case == "weather" else 0),
        FakeRetriever([] if case == "empty" else [chunk()]),
        BrokenGenerator() if case == "failure" else FakeGenerator(),
    )
    app = create_app(agent=agent, settings=Settings(internal_service_token="token"))
    payload = request()
    events = await post(app, payload)
    names = [name for name, _ in events]
    assert names[:-1] == ["progress"] * len(names[:-1]) and names[-1] == expected[0]
    assert all(data["requestId"] == str(payload.request_id) for _, data in events)
    terminal = events[-1][1]
    if expected[0] == "result":
        assert [data["stage"] for _, data in events[:-1]] == [
            "STARTED", "WEATHER", "KNOWLEDGE", "GENERATING",
        ]
        assert terminal["plan"]["degradationCodes"] == expected[1]
    else:
        assert (terminal["code"], terminal["retryable"]) == (expected[1], True)


@pytest.mark.asyncio
async def test_unexpected_failure_is_logged_with_its_message_and_traceback(caplog):
    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([chunk()]), BrokenGenerator(),
    )
    app = create_app(agent=agent, settings=Settings(internal_service_token="SECRET_TOKEN"))
    await post(app, request(), token="SECRET_TOKEN")
    errors = [r for r in caplog.records if r.levelno == logging.ERROR]
    assert len(errors) == 1
    assert isinstance(errors[0].exc_info[1], RuntimeError)
    assert "model reply broken" in caplog.text
    assert "SECRET_TOKEN" not in caplog.text


@pytest.mark.parametrize("error,expected", [
    (RuntimeError("SECRET_RESPONSE"), "失败"),
    (asyncio.CancelledError(), "取消"),
])
def test_stage_logs_one_event_and_preserves_exception(caplog, error, expected):
    logger = logging.getLogger("omitless_agent.stage_test")
    caplog.set_level(logging.INFO, logger=logger.name)
    with pytest.raises(type(error)) as caught:
        with log_stage(logger, "天气查询"):
            raise error
    assert caught.value is error
    assert len(caplog.records) == 1
    message = caplog.records[0].getMessage()
    assert "天气查询" + expected in message
    assert "durationMs=" in message
    assert "SECRET" not in message
    if expected == "失败":
        assert "errorType=RuntimeError" in message
    else:
        assert "errorType=" not in message


@pytest.mark.asyncio
async def test_concurrent_requests_keep_their_ids(caplog):
    agent = RecommendationAgent(FakeWeather(), FakeRetriever(), FakeGenerator())
    app = create_app(agent=agent, settings=Settings(internal_service_token="token"))
    caplog.set_level(logging.INFO, logger="omitless_agent")
    ids = [str(uuid4()), str(uuid4())]
    streams = await asyncio.gather(*[
        post(app, request(requestId=rid, transportation="CAR", airline=None)) for rid in ids
    ])
    for rid, events in zip(ids, streams, strict=True):
        assert events[-1][0] == "result"
        assert {data["requestId"] for _, data in events} == {rid}
    # 图节点里的日志不传请求 ID，也带上各自请求的 ID
    skipped = [r.request_id for r in caplog.records if r.getMessage() == "跳过规则检索 reason=CAR"]
    assert sorted(skipped) == sorted(ids)


@pytest.mark.asyncio
@pytest.mark.parametrize("trigger", ["stream_closed", "caller_disconnected"])
async def test_ending_the_stream_cancels_the_running_agent(trigger):
    entered, cancelled = asyncio.Event(), asyncio.Event()

    class SlowAgent:
        async def stream(self, _request):
            entered.set()
            try:
                await asyncio.Event().wait()
            except asyncio.CancelledError:
                cancelled.set()
                raise
            yield

    app = create_app(agent=SlowAgent(), settings=Settings(internal_service_token="token"))

    async def body():
        return request().model_dump(by_alias=True, mode="json")

    async def disconnected():
        return trigger == "caller_disconnected" and entered.is_set()

    route = next(r for r in app.routes if r.path == "/internal/v1/recommendations/stream")
    response = await route.endpoint(
        SimpleNamespace(json=body, is_disconnected=disconnected), authorization="Bearer token",
    )
    if trigger == "stream_closed":
        consumer = asyncio.create_task(anext(response.body_iterator))
        await asyncio.wait_for(entered.wait(), timeout=1)
        consumer.cancel()
        await asyncio.gather(consumer, return_exceptions=True)
    else:
        assert [chunk async for chunk in response.body_iterator] == []
    await asyncio.wait_for(cancelled.wait(), timeout=1)


def test_application_info_is_visible_without_enabling_dependency_info():
    code = (
        "import logging; from omitless_agent.logging_utils import configure_logging; "
        "configure_logging(); configure_logging(); "
        "logging.getLogger('omitless_agent.api').info('APP_VISIBLE'); "
        "logging.getLogger('httpx').info('DEPENDENCY_HIDDEN')"
    )
    result = subprocess.run(
        [sys.executable, "-c", code], capture_output=True, text=True, check=True,
    )
    assert result.stderr.count("APP_VISIBLE") == 1
    assert "DEPENDENCY_HIDDEN" not in result.stderr
    # 与 Java 统一的前四列：东八区时间、级别、服务名、requestId
    assert re.fullmatch(
        r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}\+08:00  INFO \[omitless-agent\] \[-\] "
        r"omitless_agent\.api : APP_VISIBLE",
        result.stderr.strip(),
    )


@pytest.mark.asyncio
async def test_model_written_degradation_codes_are_rejected():
    forged = json.dumps({**EMPTY_PLAN, "degradationCodes": ["SECRET_MODEL_FIELD"]})
    api = StubApi(completion(forged), completion(forged))
    generator = LlmGenerator(
        settings=Settings(_env_file=None, llm_api_key="test-only"), http_client=api.client(),
    )
    agent = RecommendationAgent(FakeWeather(), FakeRetriever(), generator)
    app = create_app(agent=agent, settings=Settings(internal_service_token="token"))
    events = await post(app, request(transportation="CAR", airline=None))
    # 首次和修复都写了系统字段，两次都判为校验失败，不会带着伪造的降级码返回计划
    assert len(api.bodies) == 2
    assert events[-1][0] == "error" and events[-1][1]["code"] == "GENERATION_FAILED"
    assert "SECRET_MODEL_FIELD" not in json.dumps(events, ensure_ascii=False)
