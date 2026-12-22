import asyncio
import json
import time
from datetime import date, timedelta

import httpx
import pytest
from pydantic import ValidationError

from fake_providers import FakeRetriever, FakeWeather
from omitless_agent import llm
from omitless_agent.agent import RecommendationAgent
from omitless_agent.llm import LlmGenerator, _system_prompt
from omitless_agent.models import (
    AgentRequest,
    CityInfo,
    KnowledgeChunk,
    ModelOutput,
    OutputTruncated,
)
from omitless_agent.settings import Settings

EMPTY_PLAN = {"items": [], "complianceNotices": [], "packingTips": []}
ONE_ITEM_PLAN = {
    "items": [{
        "section": "WEARABLE", "name": "防晒衣", "quantity": 1,
        "recommendationNote": None, "audience": ["ALL"], "citations": [],
    }],
    "complianceNotices": [],
    "packingTips": ["示例"],
}


def car_request(**overrides):
    values = dict(
        request_id="00000000-0000-0000-0000-000000000003",
        departure_city=CityInfo(code="310000", name="上海", location_id="101020100"),
        destination_city=CityInfo(code="110000", name="北京", location_id="101010100"),
        destination_latitude=39.9, destination_longitude=116.4, trip_purpose="TOURISM",
        adult_count=1, child_count=0, infant_count=0, elderly_count=0,
        start_date=date.today() + timedelta(days=1), travel_days=3, transportation="CAR",
    )
    values.update(overrides)
    return AgentRequest(**values)


def completion(content, finish_reason="stop", prompt_tokens=1200, completion_tokens=300):
    """Streams the reply as SSE chunks; usage arrives in a final chunk without choices"""
    base = {
        "id": "test", "object": "chat.completion.chunk", "created": 0,
        "model": "deepseek-flash",
    }
    middle = len(content) // 2
    chunks = [
        {**base, "choices": [{
            "index": 0, "delta": {"role": "assistant", "content": content[:middle]},
            "finish_reason": None,
        }]},
        {**base, "choices": [{
            "index": 0, "delta": {"content": content[middle:]}, "finish_reason": finish_reason,
        }]},
        {**base, "choices": [], "usage": {
            "prompt_tokens": prompt_tokens, "completion_tokens": completion_tokens,
            "total_tokens": prompt_tokens + completion_tokens,
        }},
    ]
    body = "".join(f"data: {json.dumps(chunk)}\n\n" for chunk in chunks) + "data: [DONE]\n\n"
    return httpx.Response(200, headers={"content-type": "text/event-stream"}, content=body)


class StubApi:
    """Answers chat completions in order and records each request body"""

    def __init__(self, *responses):
        self.responses = list(responses)
        self.bodies = []

    def __call__(self, http_request):
        self.bodies.append(json.loads(http_request.content))
        return self.responses.pop(0)

    def client(self):
        return httpx.AsyncClient(transport=httpx.MockTransport(self))


def generator(api, **settings):
    return LlmGenerator(
        settings=Settings(_env_file=None, llm_api_key="test-only", **settings),
        http_client=api.client(),
    )


def test_system_prompt_declares_output_contract():
    prompt = _system_prompt()
    assert '"items"' in prompt and '"packingTips"' in prompt
    assert "顶层只允许" in prompt
    assert "严禁把分区名当作顶层键" in prompt
    assert '"citations": ["引用片段的sourceId"]' in prompt


@pytest.mark.asyncio
async def test_generation_preserves_conditions_without_internal_fields(tmp_path, monkeypatch):
    template_file = tmp_path / "user_prompt.json.template"
    template = llm.USER_PROMPT_FILE.read_text(encoding="utf-8")
    template_file.write_text(
        template.replace('"request": {', '"templateMarker": "文件已加载", "request": {'),
        encoding="utf-8",
    )
    monkeypatch.setattr(llm, "USER_PROMPT_FILE", template_file)
    note = '酒店不提供洗漱用品；已有"多口充电器"；\n分开行动，不需要相机；$repair \\ 背包'
    request = car_request(
        request_id="00000000-0000-0000-0000-000000000001",
        trip_purpose="VISITING", accommodation="RELATIVES",
        adult_count=4, child_count=2, infant_count=1, elderly_count=1, start_date=date.today(),
        activity_tags=["HIKING"], special_needs=["CHRONIC_MEDICATION"], note=note,
    )
    api = StubApi(completion(json.dumps(EMPTY_PLAN)))
    result = await generator(api).generate(request, None, [], repair="保留一次修复")
    assert result.output.items == []

    body = api.bodies[0]
    assert body["model"] == "deepseek-flash"
    assert body["response_format"] == {"type": "json_object"}
    assert body["max_tokens"] == 8192
    assert "max_completion_tokens" not in body
    assert body["thinking"] == {"type": "disabled"}
    # 流式返回：CDN 回源超时只看多久没收到数据，非流式长时间无输出会被掐断
    assert body["stream"] is True
    assert body["stream_options"] == {"include_usage": True}
    assert body["messages"][0]["content"] == llm.SYSTEM_PROMPT_FILE.read_text(
        encoding="utf-8"
    ).strip()
    data = json.loads(body["messages"][1]["content"])
    context = data["request"]
    assert data["templateMarker"] == "文件已加载"
    assert context["note"] == note
    assert context["travelers"] == {
        "adultCount": 4, "childCount": 2, "infantCount": 1, "elderlyCount": 1,
    }
    assert context["trip"]["departureCity"] == "上海"
    assert context["trip"]["startDate"] == date.today().isoformat()
    assert context["trip"]["tripPurpose"] == "VISITING"
    assert context["trip"]["accommodation"] == "RELATIVES"
    assert context["specialNeeds"] == ["CHRONIC_MEDICATION"]
    assert context["activityTags"] == ["HIKING"]
    assert data["repair"] == "保留一次修复"
    assert data["weather"] is None
    assert data["knowledge"] == []
    assert context["trip"]["airline"] is None
    assert context["trip"]["baggageMode"] is None
    for field in ("requestId", "locationId", "destinationLatitude", "destinationLongitude"):
        assert field not in body["messages"][1]["content"]

    # 模板问题在发请求之前就失败
    for invalid_template, error in (
        ('{"note": $unknown}', KeyError),
        ('{"note": $note', json.JSONDecodeError),
    ):
        template_file.write_text(invalid_template, encoding="utf-8")
        with pytest.raises(error):
            await generator(api).generate(request, None, [])
    monkeypatch.setattr(llm, "USER_PROMPT_FILE", tmp_path / "missing.json.template")
    with pytest.raises(FileNotFoundError):
        await generator(api).generate(request, None, [])
    assert len(api.bodies) == 1


@pytest.mark.asyncio
async def test_knowledge_carries_effective_dates_for_trips_across_rule_changes():
    entry = KnowledgeChunk(
        "rule-1", "规则", "充电宝须随身携带", "https://example.com/rule",
        transportation="AIR", topics=["BATTERY"], effective_from="2099-07-02",
    )
    api = StubApi(completion(json.dumps(EMPTY_PLAN)))
    await generator(api).generate(car_request(), None, [entry])
    knowledge = json.loads(api.bodies[0]["messages"][1]["content"])["knowledge"]
    assert (knowledge[0]["effectiveFrom"], knowledge[0]["effectiveTo"]) == ("2099-07-02", None)


@pytest.mark.asyncio
async def test_generation_returns_parsed_fields_with_usage():
    api = StubApi(completion(json.dumps(ONE_ITEM_PLAN), prompt_tokens=1500, completion_tokens=420))
    result = await generator(api).generate(car_request(), None, [])
    assert result.output.items[0].name == "防晒衣"
    assert (result.model, result.input_tokens, result.output_tokens) == (
        "deepseek-flash", 1500, 420,
    )
    assert result.duration_ms >= 0


@pytest.mark.parametrize("field,value", [
    ("degradationCodes", ["SECRET_MODEL_FIELD"]),
    ("generationMeta", {"model": "forged"}),
    ("sources", []),
    ("weather", None),
])
@pytest.mark.asyncio
async def test_model_written_system_fields_fail_validation(field, value):
    api = StubApi(completion(json.dumps({**EMPTY_PLAN, field: value})))
    with pytest.raises(RuntimeError, match="does not match") as caught:
        await generator(api).generate(car_request(), None, [])
    assert isinstance(caught.value.__cause__, ValidationError)


@pytest.mark.asyncio
async def test_model_cites_entries_by_source_id_only():
    plan = {**ONE_ITEM_PLAN, "items": [{**ONE_ITEM_PLAN["items"][0], "citations": ["rule-1"]}]}
    api = StubApi(completion(json.dumps(plan, ensure_ascii=False)))
    result = await generator(api).generate(car_request(), None, [])
    assert result.output.items[0].citations == ["rule-1"]

    # 旧格式的完整引用对象不再接受，修复提示写明是哪个字段
    plan["items"][0]["citations"] = [{"sourceId": "rule-1", "title": "规则"}]
    api = StubApi(completion(json.dumps(plan, ensure_ascii=False)))
    with pytest.raises(RuntimeError, match=r"items\[0\]\.citations\[0\]"):
        await generator(api).generate(car_request(), None, [])


@pytest.mark.asyncio
async def test_extra_body_replaces_vendor_parameters():
    api = StubApi(completion(json.dumps(EMPTY_PLAN)), completion(json.dumps(EMPTY_PLAN)))
    for extra_body in ({"enable_thinking": False}, {}):
        await generator(api, llm_extra_body=extra_body).generate(car_request(), None, [])
    assert api.bodies[0]["enable_thinking"] is False
    assert "thinking" not in api.bodies[0]
    assert "thinking" not in api.bodies[1] and "enable_thinking" not in api.bodies[1]


@pytest.mark.asyncio
async def test_unknown_model_categories_do_not_trigger_regeneration(caplog):
    plan = {
        **ONE_ITEM_PLAN,
        "items": [
            {**ONE_ITEM_PLAN["items"][0], "name": name, "category": "UNDERWEAR"}
            for name in ("内衣", "内裤")
        ],
    }
    api = StubApi(completion(json.dumps(plan, ensure_ascii=False)))
    agent = RecommendationAgent(FakeWeather(), FakeRetriever(), generator(api))
    result = await agent.run(car_request())

    clothes = [item for item in result.items if item.name in {"内衣", "内裤"}]
    assert len(clothes) == 2
    assert all(item.category == "OTHER" and item.quantity == 1 for item in clothes)
    assert len(api.bodies) == 1
    assert result.generation_meta["repairCount"] == 0
    assert "UNDERWEAR" in caplog.text and "OTHER" in caplog.text


@pytest.mark.parametrize("category", [None, 1, [], {}])
@pytest.mark.asyncio
async def test_model_category_with_wrong_type_still_fails_validation(category):
    plan = {**ONE_ITEM_PLAN, "items": [{**ONE_ITEM_PLAN["items"][0], "category": category}]}
    api = StubApi(completion(json.dumps(plan)))
    with pytest.raises(RuntimeError, match=r"items\[0\]\.category"):
        await generator(api).generate(car_request(), None, [])


@pytest.mark.asyncio
async def test_schema_failure_names_each_broken_field_for_the_repair():
    plan = {
        "items": [{**ONE_ITEM_PLAN["items"][0], "section": "SPORTS", "category": "UNDERWEAR"}],
        "complianceNotices": [{"title": "充电宝", "text": "限" * 501, "citations": []}],
        "packingTips": [],
    }
    api = StubApi(completion(json.dumps(plan, ensure_ascii=False)))
    with pytest.raises(RuntimeError) as caught:
        await generator(api).generate(car_request(), None, [])
    message = str(caught.value)
    assert "items[0].section 取值 'SPORTS' 不在允许的取值中" in message
    assert "complianceNotices[0].text 超过 500 字" in message


@pytest.mark.asyncio
async def test_truncated_output_raises_truncation_error():
    api = StubApi(completion('{"items": [', finish_reason="length"))
    with pytest.raises(OutputTruncated, match="max_tokens=8192"):
        await generator(api).generate(car_request(), None, [])


@pytest.mark.asyncio
async def test_invalid_json_is_repaired_once_and_usage_is_recorded():
    api = StubApi(
        completion("{not json"),
        completion(json.dumps(ONE_ITEM_PLAN), prompt_tokens=1800, completion_tokens=500),
    )
    agent = RecommendationAgent(FakeWeather(), FakeRetriever(), generator(api))
    result = await agent.run(car_request())
    assert len(api.bodies) == 2
    assert json.loads(api.bodies[1]["messages"][1]["content"])["repair"]
    meta = result.generation_meta
    assert {key: meta[key] for key in ("model", "inputTokens", "outputTokens", "repairCount")} == {
        "model": "deepseek-flash", "inputTokens": 1800, "outputTokens": 500, "repairCount": 1,
    }
    assert meta["durationMs"] >= 0
    assert meta["ruleAdjustments"] == [
        {"ruleId": "driving-license", "action": "ADDED", "itemName": "驾驶证"},
    ]


@pytest.mark.asyncio
async def test_truncated_output_does_not_enter_repair():
    api = StubApi(completion('{"items": [', finish_reason="length"))
    agent = RecommendationAgent(FakeWeather(), FakeRetriever(), generator(api))
    with pytest.raises(OutputTruncated):
        await agent.run(car_request())
    assert len(api.bodies) == 1


def test_generator_initializes_configurable_timeout():
    api = StubApi()
    assert generator(api, llm_timeout=90).timeout == 90


@pytest.mark.asyncio
async def test_generation_time_budget_is_not_extended_by_keep_alive_lines():
    async def keep_alive_lines():
        while True:
            yield b"\n"
            await asyncio.sleep(0.01)

    api = StubApi(httpx.Response(200, content=keep_alive_lines()))
    model = generator(api)
    model.timeout = 0.05
    started = time.perf_counter()
    with pytest.raises(asyncio.TimeoutError):
        await model.generate(car_request(), None, [])
    assert time.perf_counter() - started < 1


def test_model_output_accepts_only_model_fields():
    output = ModelOutput.model_validate(ONE_ITEM_PLAN)
    assert output.items[0].section == "WEARABLE"
    with pytest.raises(ValidationError):
        ModelOutput.model_validate({**ONE_ITEM_PLAN, "generationMeta": {}})
