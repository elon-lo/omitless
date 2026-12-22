import asyncio
import dataclasses
import json
from datetime import date, timedelta
from pathlib import Path

import pytest
from pydantic import BaseModel, ValidationError

from fake_providers import FakeGenerator, FakeRetriever, FakeWeather
from omitless_agent.agent import RecommendationAgent
from omitless_agent.graph import resolve_source_id
from omitless_agent.guardrails import DEGRADED_NOTICE_TEXT, review_output
from omitless_agent.models import (
    AgentRequest,
    GenerateRequest,
    Generation,
    GuardrailFailure,
    KnowledgeChunk,
    KnowledgeUnavailable,
    ModelItem,
    ModelOutput,
    RecommendationItem,
    RecommendationOutput,
)


def request(**overrides):
    value = {
        "requestId": "00000000-0000-0000-0000-000000000001",
        "departureCity": {"code": "110000", "name": "北京", "locationId": "101010100"},
        "destinationCity": {"code": "460200", "name": "三亚", "locationId": "101310201"},
        "destinationLatitude": 18.2533,
        "destinationLongitude": 109.5083,
        "tripPurpose": "TOURISM",
        "adultCount": 2,
        "childCount": 1,
        "infantCount": 0,
        "elderlyCount": 0,
        "startDate": (date.today() + timedelta(days=1)).isoformat(),
        "travelDays": 5,
        "transportation": "AIR",
        "airline": "CA",
        "activityTags": ["BEACH"],
        "specialNeeds": [],
        "note": "需要参加一次正式晚宴",
    }
    value.update(overrides)
    return AgentRequest.model_validate(value)


@pytest.mark.parametrize("field,value", [
    ("destinationLatitude", None), ("destinationLatitude", 91),
    ("destinationLongitude", None), ("destinationLongitude", 181),
])
def test_agent_rejects_invalid_coordinates(field, value):
    with pytest.raises(ValidationError):
        request(**{field: value})


def test_city_requires_location_id():
    with pytest.raises(ValidationError):
        request(departureCity={"code": "110000", "name": "北京"})


def test_trip_context_fields_are_validated():
    assert request(airline=None).airline is None
    assert request(baggageMode="CARRY_ON_ONLY", accommodation="CAMPSITE").baggage_mode
    for overrides in (
        {"tripPurpose": None},
        {"tripPurpose": "LEISURE"},
        {"activityTags": ["LEISURE"]},
        {"specialNeeds": ["INFANT"]},
        {"airline": "OTHER"},
        {"accommodation": "HOSTEL"},
    ):
        with pytest.raises(ValidationError):
            request(**overrides)


@pytest.mark.parametrize("audience,expected", [
    (["INFANT"], ["INFANT"]), (["INFANT", "ADULT"], ["ADULT", "INFANT"]),
    (["ADULT", "CHILD", "INFANT"], ["ALL"]),
])
def test_guardrail_orders_infant_audience(audience, expected):
    output = RecommendationOutput(items=[RecommendationItem(
        section="ESSENTIAL_CARRY", name="尿不湿", quantity=10, audience=audience,
    )])
    assert review_output(request(infantCount=1), output, []).output_problems == []
    assert output.items[0].audience == expected


def test_guardrail_rejects_infant_audience_without_infants():
    output = RecommendationOutput(items=[RecommendationItem(
        section="ESSENTIAL_CARRY", name="尿不湿", quantity=10, audience=["INFANT"],
    )])
    [problem] = review_output(request(), output, []).output_problems
    assert "适用人群" in problem


def chunk():
    return KnowledgeChunk(
        "rule-1", "官方规则", "规则内容", "https://example.com/rule",
        transportation="AIR", carrier_code="CA", topics=["BATTERY"],
    )


def train_chunk():
    return KnowledgeChunk(
        "train-rule-1", "铁路规则", "规则内容", "https://example.com/train-rule",
        transportation="TRAIN", topics=["SHARP"],
    )


@pytest.mark.asyncio
async def test_citations_are_built_from_selected_entries_and_unknown_ids_are_dropped():
    class IdCitingGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            generation = await super().generate(request, weather, chunks, repair)
            generation.output.compliance_notices[0].citations = ["rule-1", "made-up", "rule-1"]
            generation.output.items[0].citations = ["made-up"]
            return generation

    agent = RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), IdCitingGenerator())
    result = await agent.run(request())
    assert result.compliance_notices[0].citations == [chunk().citation()]
    assert result.items[0].citations == []


CA_BATTERY = "cn-air-ca-conditions-spare-battery"
# 评测中模型写过的错编号，多了一段 ca-
CA_BATTERY_MISCOPY = "cn-air-ca-ca-conditions-spare-battery"


@pytest.mark.asyncio
async def test_miscopied_source_id_is_corrected_to_the_selected_entry():
    class MiscopyingGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            generation = await super().generate(request, weather, chunks, repair)
            generation.output.compliance_notices[0].citations = [CA_BATTERY_MISCOPY]
            return generation

    carrier_rule = dataclasses.replace(chunk(), source_id=CA_BATTERY)
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([carrier_rule]), MiscopyingGenerator())
    result = await agent.run(request())
    assert result.compliance_notices[0].citations == [carrier_rule.citation()]
    assert result.generation_meta["correctedSourceIds"] == [
        {"sourceId": CA_BATTERY_MISCOPY, "correctedTo": CA_BATTERY},
    ]


def test_source_id_is_corrected_only_when_exactly_one_selected_entry_is_close():
    def entries(*source_ids):
        return {source_id: chunk() for source_id in source_ids}

    sc_battery = "cn-air-sc-conditions-spare-battery"
    assert resolve_source_id(CA_BATTERY, entries(CA_BATTERY, sc_battery)) == CA_BATTERY
    # 两条都够接近时无法判断模型想引哪一条
    assert resolve_source_id(CA_BATTERY_MISCOPY, entries(CA_BATTERY, sc_battery)) is None
    # 评测中 3C 条目抄错后最接近的是另一条，相似度 0.824，不纠正
    notes, recall = "cn-air-caac-baggage-guide-battery-notes", "cn-air-caac-power-bank-3c-3c-recall"
    miscopy = "cn-air-caac-baggage-guide-battery-3c-3c-recall"
    assert resolve_source_id(miscopy, entries(notes, recall)) is None


@pytest.mark.parametrize("audience,expected", [
    (["ALL"], ["ALL"]), (["CHILD", "ADULT"], ["ALL"]), (["ADULT"], ["ADULT"]),
    (["ADULT", "ADULT"], ["ADULT"]),
])
def test_guardrail_normalizes_present_audiences(audience, expected):
    output = RecommendationOutput(items=[RecommendationItem(
        section="IN_LUGGAGE", name="上衣", quantity=2, audience=audience,
    )])
    assert review_output(request(), output, []).output_problems == []
    assert output.items[0].audience == expected


@pytest.mark.parametrize("audience", [
    ["ELDERLY"], ["ADULT", "ELDERLY"], ["ALL", "ADULT"], ["INFANT"],
])
def test_guardrail_rejects_nonstandard_or_absent_audiences(audience):
    output = RecommendationOutput(items=[RecommendationItem(
        section="IN_LUGGAGE", name="上衣", quantity=2, audience=audience,
    )])
    [problem] = review_output(request(), output, []).output_problems
    assert "适用人群" in problem


@pytest.mark.asyncio
async def test_invalid_audience_uses_existing_one_repair_flow():
    class InvalidAudienceGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            generation = await super().generate(request, weather, chunks, repair)
            generation.output.items[0].audience = ["ELDERLY"] if repair is None else ["ALL"]
            return generation

    generator = InvalidAudienceGenerator()
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), generator)
    result = await agent.run(request())
    assert generator.calls == 2
    assert result.items[0].audience == ["ALL"]


@pytest.mark.asyncio
async def test_stream_reports_each_stage_then_the_plan():
    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([chunk()]), FakeGenerator()
    )
    updates = [update async for update in agent.stream(request())]
    assert [update["stage"] for update in updates[:-1]] == [
        "STARTED", "WEATHER", "KNOWLEDGE", "GENERATING",
    ]
    assert updates[-1].items[0].name == "身份证"


@pytest.mark.asyncio
async def test_finished_state_holds_only_json_serializable_data():
    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([chunk()]), FakeGenerator()
    )
    state = await agent.workflow.ainvoke({"request": request()}, context=agent.context)

    # 只认数据类型，回调、事件之类的对象会在这里抛 TypeError
    def encode(value):
        if isinstance(value, BaseModel):
            return value.model_dump(mode="json", by_alias=True)
        if dataclasses.is_dataclass(value):
            return dataclasses.asdict(value)
        raise TypeError(type(value).__name__)

    restored = json.loads(json.dumps(state, default=encode, ensure_ascii=False))
    assert set(restored) == {
        "request", "weather", "chunks", "output", "degradation_codes", "attempts", "last_error",
    }
    assert restored["output"]["items"]


@pytest.mark.asyncio
async def test_weather_degrades_without_retrying_the_entire_stage():
    weather = FakeWeather(failures_before_success=2)
    agent = RecommendationAgent(weather, FakeRetriever([chunk()]), FakeGenerator())
    result = await agent.run(request())
    assert weather.calls == 1
    assert "WEATHER_UNAVAILABLE" in result.degradation_codes
    assert result.weather and not result.weather.available



@pytest.mark.asyncio
async def test_notice_without_citations_is_dropped_without_a_repair():
    generator = FakeGenerator(invalid_first=True)
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), generator)
    result = await agent.run(request())
    assert generator.calls == 1
    assert result.compliance_notices == []
    assert result.degradation_codes == ["NOTICE_UNVERIFIED"]
    assert [record["action"] for record in result.generation_meta["droppedNotices"]] == ["DROPPED"]


@pytest.mark.asyncio
async def test_notice_with_a_number_missing_from_its_source_is_degraded_without_a_repair():
    class InventedNumberGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            generation = await super().generate(request, weather, chunks, repair)
            generation.output.compliance_notices[0].text = "充电宝容量不超过20000mAh。"
            return generation

    generator = InventedNumberGenerator()
    result = await agent_with(generator).run(request())
    assert generator.calls == 1
    [notice] = result.compliance_notices
    assert (notice.title, notice.text, notice.verified) == (
        "禁止和限制携带物品核对", DEGRADED_NOTICE_TEXT, False,
    )
    assert notice.citations
    assert result.degradation_codes == ["NOTICE_UNVERIFIED"]
    [record] = result.generation_meta["droppedNotices"]
    assert (record["title"], record["action"]) == ("禁止和限制携带物品核对", "DEGRADED")
    assert "20000mAh" in record["reason"]


@pytest.mark.asyncio
async def test_repair_hint_lists_item_and_notice_problems_together():
    class TwoProblemsGenerator(FakeGenerator):
        def __init__(self):
            super().__init__()
            self.repairs = []

        async def generate(self, request, weather, chunks, repair=None):
            self.repairs.append(repair)
            generation = await super().generate(request, weather, chunks, repair)
            if repair is None:
                generation.output.items[0].audience = ["ELDERLY"]
                generation.output.compliance_notices[0].text = "充电宝容量不超过20000mAh。"
            return generation

    generator = TwoProblemsGenerator()
    result = await agent_with(generator).run(request())
    assert generator.calls == 2
    assert "适用人群" in generator.repairs[1] and "20000mAh" in generator.repairs[1]
    assert result.compliance_notices
    assert result.degradation_codes == []
    assert result.generation_meta["droppedNotices"] == []


@pytest.mark.asyncio
async def test_finished_plan_cites_the_rule_behind_the_power_bank():
    power_bank_rule = dataclasses.replace(chunk(), content="充电宝须随身携带")
    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([power_bank_rule]), FakeGenerator()
    )
    result = await agent.run(request())
    power_bank = next(value for value in result.items if value.category == "POWERBANK")
    assert [citation.source_id for citation in power_bank.citations] == ["rule-1"]


@pytest.mark.asyncio
async def test_power_bank_note_keeps_only_quantities_its_cited_rule_states():
    class MahNoteGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            generation = await super().generate(request, weather, chunks, repair)
            power_bank = next(
                value for value in generation.output.items if value.category == "POWERBANK"
            )
            power_bank.recommendation_note = "20000mAh 以内可随身携带。全组共享补电。"
            return generation

    power_bank_rule = dataclasses.replace(chunk(), content="充电宝须随身携带")
    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([power_bank_rule]), MahNoteGenerator()
    )
    result = await agent.run(request())
    power_bank = next(value for value in result.items if value.category == "POWERBANK")
    assert power_bank.recommendation_note == "全组共享补电。"
    assert result.generation_meta["removedNoteSentences"] == [
        {"itemName": "充电宝", "numbers": "20000mAh", "sentence": "20000mAh 以内可随身携带。"},
    ]


@pytest.mark.asyncio
async def test_generation_failure_repairs_once():
    class FailingFirstGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            if repair is None:
                self.calls += 1
                raise RuntimeError("invalid structured response")
            return await super().generate(request, weather, chunks, repair)

    generator = FailingFirstGenerator()
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), generator)

    result = await agent.run(request())

    assert generator.calls == 2
    assert result.items


@pytest.mark.asyncio
async def test_timeout_without_message_is_still_repaired():
    class TimeoutFirstGenerator(FakeGenerator):
        def __init__(self):
            super().__init__()
            self.repairs = []

        async def generate(self, request, weather, chunks, repair=None):
            self.repairs.append(repair)
            if len(self.repairs) == 1:
                self.calls += 1
                raise asyncio.TimeoutError()
            return await super().generate(request, weather, chunks, repair)

    generator = TimeoutFirstGenerator()
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), generator)

    result = await agent.run(request())

    assert generator.calls == 2
    assert generator.repairs[1] == "TimeoutError"
    assert result.items


@pytest.mark.asyncio
async def test_air_without_knowledge_fails_safely():
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([]), FakeGenerator())
    with pytest.raises(Exception, match="官方运输规则"):
        await agent.run(request())


@pytest.mark.asyncio
async def test_air_qdrant_failure_is_not_replaced_by_generation():
    class BrokenRetriever:
        async def retrieve(self, *_):
            raise RuntimeError("collection missing")

    agent = RecommendationAgent(FakeWeather(), BrokenRetriever(), FakeGenerator())
    with pytest.raises(KnowledgeUnavailable, match="官方运输规则"):
        await agent.run(request())


@pytest.mark.asyncio
async def test_car_skips_knowledge_and_generates_without_compliance_notice():
    retriever = FakeRetriever([chunk()])
    agent = RecommendationAgent(FakeWeather(), retriever, FakeGenerator())
    result = await agent.run(request(transportation="CAR", airline=None))
    assert result.items
    assert result.compliance_notices == []
    assert retriever.calls == 0


@pytest.mark.asyncio
async def test_train_generates_cited_compliance_notice():
    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([train_chunk()]), FakeGenerator()
    )
    result = await agent.run(request(transportation="TRAIN", airline=None))
    assert result.compliance_notices[0].citations[0].source_id == "train-rule-1"


async def cancel_when(started, count, agent):
    """Run the agent in a task and cancel it once count slow calls have started"""
    task = asyncio.create_task(agent.run(request()))
    while len(started) < count:
        await asyncio.sleep(0)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task


@pytest.mark.asyncio
async def test_cancelling_the_task_cancels_both_context_branches():
    started, cancelled = [], []

    async def slow(name):
        started.append(name)
        try:
            await asyncio.sleep(60)
        except asyncio.CancelledError:
            cancelled.append(name)
            raise

    class SlowWeather(FakeWeather):
        async def fetch(self, _request):
            await slow("weather")

    class SlowRetriever(FakeRetriever):
        async def retrieve(self, _request):
            await slow("retriever")

    agent = RecommendationAgent(SlowWeather(), SlowRetriever(), FakeGenerator())
    await cancel_when(started, 2, agent)
    assert sorted(cancelled) == ["retriever", "weather"]


@pytest.mark.asyncio
async def test_cancellation_during_generation_does_not_enter_repair():
    started = []

    class SlowGenerator(FakeGenerator):
        async def generate(self, request, weather, chunks, repair=None):
            self.calls += 1
            started.append(repair)
            await asyncio.sleep(60)

    generator = SlowGenerator()
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), generator)
    await cancel_when(started, 1, agent)
    assert generator.calls == 1


@pytest.mark.asyncio
async def test_context_fields_filled_deterministically():
    class BareGenerator:
        async def generate(self, request, weather, chunks, repair=None):
            return Generation(ModelOutput(
                items=[
                    ModelItem(
                        section="ESSENTIAL_CARRY",
                        name="身份证",
                        quantity=1,
                        audience=["ADULT"],
                    )
                ]
            ), model="bare")

    agent = RecommendationAgent(
        FakeWeather(), FakeRetriever([chunk()]), BareGenerator()
    )
    result = await agent.run(request())
    assert result.sources[0].source_id == "rule-1"
    assert result.sources[0].excerpt == "规则内容"
    assert result.weather is not None


def test_contract_fixture_is_valid():
    root = Path(__file__).parents[2]
    input_payload = json.loads(
        (root / "contracts" / "generate-input.json").read_text(encoding="utf-8")
    )
    output_payload = json.loads(
        (root / "contracts" / "recommendation-output.json").read_text(encoding="utf-8")
    )
    assert GenerateRequest.model_validate(input_payload).transportation == "AIR"
    output = RecommendationOutput.model_validate(output_payload)
    assert output.items[0].section == "ESSENTIAL_CARRY"
    assert output.items[0].category == "ID_CARD"
    assert output.items[0].audience == ["ADULT"]
    assert output.compliance_notices[0].title == "充电宝与锂电池携带限制"
    # 第二条是降级后的提醒，正文与 Agent 写入的固定文案一致
    assert [notice.verified for notice in output.compliance_notices] == [True, False]
    assert output.compliance_notices[1].text == DEGRADED_NOTICE_TEXT
    cited = {citation.source_id for citation in output.compliance_notices[0].citations}
    assert cited <= {source.source_id for source in output.sources}
    assert output.sources[0].excerpt.startswith("充电宝、锂电池禁止作为行李托运")


def test_sse_contract_fixture_is_valid():
    root = Path(__file__).parents[2]
    records = [
        json.loads(line)
        for line in (
            root / "contracts" / "sse-events.ndjson"
        ).read_text(encoding="utf-8").splitlines()
    ]
    assert [record["data"]["stage"] for record in records if record["event"] == "progress"] == [
        "STARTED", "WEATHER", "KNOWLEDGE", "GENERATING", "SAVING"
    ]
    assert {record["event"] for record in records} == {"progress", "result", "error"}
    for record in records:
        assert record["data"]["requestId"] == "00000000-0000-0000-0000-000000000001"
        if record["event"] == "result":
            assert "plan" in record["data"]
        if record["event"] == "error":
            assert record["data"]["code"] and isinstance(record["data"]["retryable"], bool)


def test_guardrail_flags_child_reusing_adult_wearable():
    output = RecommendationOutput(
        items=[
            RecommendationItem(
                section="IN_LUGGAGE",
                name="备用长裤",
                quantity=1,
                audience=["ADULT"],
                recommendationNote="成人每人备用1条，儿童可复用成人备用裤，无需额外多带",
            )
        ]
    )
    [problem] = review_output(request(childCount=1), output, [chunk()]).output_problems
    assert "严禁跨人群让儿童复用成人合身衣物或鞋袜" in problem


def test_guardrail_flags_transportation_rules_in_car_mode():
    output = RecommendationOutput(
        items=[
            RecommendationItem(
                section="ESSENTIAL_CARRY",
                name="防晒喷雾",
                quantity=1,
                audience=["ALL"],
                recommendationNote="根据民航局随身携带限制，单瓶不得超过100ml",
            )
        ]
    )
    review = review_output(request(transportation="CAR", airline=None), output, [])
    assert review.output_problems == ["自驾场景不能在说明或建议中引用航空铁路运输规定"]


class RiskyGenerator(FakeGenerator):
    """Adds a checked power bank and a lighter, optionally dropping the identity document"""

    def __init__(self, drop_id=False):
        super().__init__()
        self.drop_id = drop_id

    async def generate(self, request, weather, chunks, repair=None):
        generation = await super().generate(request, weather, chunks, repair)
        output = generation.output
        if self.drop_id:
            output.items = []
        output.items += [
            ModelItem(
                section="IN_LUGGAGE", name="充电宝", category="POWERBANK",
                quantity=1, audience=["ALL"],
            ),
            ModelItem(section="ESSENTIAL_CARRY", name="打火机", quantity=1, audience=["ADULT"]),
        ]
        return generation


class InvalidGenerator(FakeGenerator):
    """Always fails the guardrail, or raises on every call"""

    def __init__(self, raise_always=False):
        super().__init__()
        self.raise_always = raise_always

    async def generate(self, request, weather, chunks, repair=None):
        if self.raise_always:
            self.calls += 1
            raise RuntimeError("invalid structured response")
        generation = await super().generate(request, weather, chunks, repair)
        generation.output.items[0].audience = ["ELDERLY"]
        return generation


def agent_with(generator):
    return RecommendationAgent(FakeWeather(), FakeRetriever([chunk()]), generator)


@pytest.mark.asyncio
async def test_hard_rules_adjust_the_plan_after_guardrail_and_record_each_adjustment():
    result = await agent_with(RiskyGenerator(drop_id=True)).run(request(specialNeeds=[]))
    items = {item.name: item for item in result.items}
    assert "打火机" not in items
    assert items["充电宝"].section == "ESSENTIAL_CARRY"
    assert "民航规定" in items["充电宝"].recommendation_note
    assert (items["身份证件"].quantity, items["身份证件"].audience) == (2, ["ADULT"])
    minor_id = items["儿童有效身份证件"]
    assert (minor_id.quantity, minor_id.audience) == (1, ["CHILD"])
    assert result.generation_meta["ruleAdjustments"] == [
        {"ruleId": "air-lithium-battery", "action": "MOVED", "itemName": "充电宝"},
        {"ruleId": "air-fire-source", "action": "REMOVED", "itemName": "打火机"},
        {"ruleId": "id-document", "action": "ADDED", "itemName": "身份证件"},
        {"ruleId": "minor-id-document", "action": "ADDED", "itemName": "儿童有效身份证件"},
    ]
    # 生成元数据由图组装，记录的是模型调用本身，生成器写不进其他字段
    assert result.generation_meta["model"] == "fake"
    assert result.generation_meta["repairCount"] == 0


@pytest.mark.asyncio
async def test_plan_without_omissions_records_no_adjustments():
    result = await agent_with(FakeGenerator()).run(request())
    assert result.generation_meta["ruleAdjustments"] == []
    assert result.generation_meta["removedNoteSentences"] == []


@pytest.mark.asyncio
async def test_power_bank_cites_the_selected_3c_entry():
    class SilentOn3CGenerator(FakeGenerator):
        """Leaves the power bank without a note, as a model that forgets 3C would"""

        async def generate(self, request, weather, chunks, repair=None):
            generation = await super().generate(request, weather, chunks, repair)
            for item in generation.output.items:
                if item.name == "充电宝":
                    item.recommendation_note = None
            return generation

    three_c = dataclasses.replace(
        chunk(), source_id="rule-3c", carrier_code="",
        content="禁止携带没有3C标识的充电宝乘坐境内航班",
    )
    agent = RecommendationAgent(FakeWeather(), FakeRetriever([three_c]), SilentOn3CGenerator())
    result = await agent.run(request())
    power_bank = next(item for item in result.items if item.name == "充电宝")
    assert [citation.source_id for citation in power_bank.citations] == ["rule-3c"]
    assert "3C 标识" in power_bank.recommendation_note
    assert result.generation_meta["ruleAdjustments"] == [
        {"ruleId": "air-power-bank-3c", "action": "NOTED", "itemName": "充电宝"},
    ]


@pytest.mark.parametrize("generator_options,error", [
    ({}, GuardrailFailure), ({"raise_always": True}, RuntimeError),
])
@pytest.mark.asyncio
async def test_failed_repair_keeps_the_error(generator_options, error):
    generator = InvalidGenerator(**generator_options)
    with pytest.raises(error):
        await agent_with(generator).run(request())
    assert generator.calls == 2
