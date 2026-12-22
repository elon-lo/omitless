from datetime import date, timedelta

import pytest

from fake_providers import FakeGenerator, FakeRetriever, FakeWeather
from omitless_agent.agent import RecommendationAgent
from omitless_agent.models import AgentRequest, KnowledgeChunk

RULE_CHUNKS = [
    KnowledgeChunk(
        source_id="test-air-power-bank",
        title="测试用民航充电宝规则",
        content="充电宝等备用锂电池严禁托运，只能随身携带；严禁携带无 3C 标识或召回批次充电宝乘机",
        source_url="https://example.com/air-power-bank",
        transportation="AIR",
        carrier_code="CA",
        topics=["BATTERY"],
    ),
    KnowledgeChunk(
        source_id="test-rail-prohibited",
        title="测试用铁路禁止携带物品目录",
        content="禁止随身携带易燃易爆、管制刀具等危险品进站乘车",
        source_url="https://example.com/rail-prohibited",
        transportation="TRAIN",
        topics=["FIRE", "SHARP"],
    ),
]
TRAVELERS = {
    "仅成人": {"adultCount": 2},
    "成人与儿童": {"adultCount": 2, "childCount": 1},
    "成人与婴儿": {"adultCount": 2, "infantCount": 1},
    "成人与老人": {"adultCount": 1, "elderlyCount": 2},
    "全部人群": {"adultCount": 2, "childCount": 1, "infantCount": 1, "elderlyCount": 1},
}
SECTIONS = {"ESSENTIAL_CARRY", "WEARABLE", "IN_LUGGAGE"}


def trip(transportation, **overrides):
    payload = {
        "requestId": "00000000-0000-0000-0000-000000000001",
        "departureCity": {"code": "110000", "name": "北京", "locationId": "101010100"},
        "destinationCity": {"code": "460200", "name": "三亚", "locationId": "101310201"},
        "destinationLatitude": 18.2533,
        "destinationLongitude": 109.5083,
        "tripPurpose": "TOURISM",
        "adultCount": 0,
        "childCount": 0,
        "infantCount": 0,
        "elderlyCount": 0,
        "startDate": (date.today() + timedelta(days=1)).isoformat(),
        "travelDays": 5,
        "transportation": transportation,
        "airline": "CA" if transportation == "AIR" else None,
    }
    payload.update(overrides)
    return AgentRequest.model_validate(payload)


def demo_agent():
    return RecommendationAgent(
        FakeWeather(), FakeRetriever(RULE_CHUNKS), FakeGenerator(),
    )


@pytest.mark.parametrize("transportation", ["AIR", "TRAIN", "CAR"])
@pytest.mark.parametrize("travelers", TRAVELERS.values(), ids=TRAVELERS.keys())
@pytest.mark.asyncio
async def test_demo_plan_is_complete_and_needs_no_rule_adjustments(travelers, transportation):
    result = await demo_agent().run(trip(transportation, **travelers))
    assert 12 <= len(result.items) <= 20
    assert {item.section for item in result.items} == SECTIONS
    assert result.generation_meta["ruleAdjustments"] == []
    infant_items = [item.name for item in result.items if item.audience == ["INFANT"]]
    assert bool(infant_items) == ("infantCount" in travelers)
    cited = {c.source_id for notice in result.compliance_notices for c in notice.citations}
    assert {source.transportation for source in result.sources} <= {transportation}
    assert bool(cited) == (transportation != "CAR")


@pytest.mark.asyncio
async def test_demo_quantities_follow_travelers_and_trip_days():
    result = await demo_agent().run(
        trip("AIR", adultCount=2, elderlyCount=1, childCount=1, travelDays=2),
    )
    quantity = {item.name: item.quantity for item in result.items}
    assert quantity["身份证"] == 3
    assert quantity["充电宝"] == 2
    assert quantity["上衣"] == 4


@pytest.mark.asyncio
async def test_demo_trip_context_and_special_needs_need_no_rule_adjustments():
    request = trip(
        "AIR", adultCount=2, infantCount=1, tripPurpose="BUSINESS",
        activityTags=["BEACH", "HIKING", "SNOW", "PHOTOGRAPHY"], accommodation="RENTAL",
        baggageMode="CARRY_ON_ONLY",
        specialNeeds=["PREGNANCY", "CHRONIC_MEDICATION", "LIMITED_MOBILITY", "MENSTRUAL_CARE"],
    )
    result = await demo_agent().run(request)
    names = {item.name for item in result.items}
    assert {"笔记本电脑", "泳衣", "徒步鞋", "保暖手套", "相机", "纸尿裤"} <= names
    assert {"长期用药", "产检资料", "折叠手杖", "卫生巾"} <= names
    assert result.generation_meta["ruleAdjustments"] == []
