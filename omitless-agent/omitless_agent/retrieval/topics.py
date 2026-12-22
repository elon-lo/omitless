"""Rule topics that tag knowledge entries and decide which entries a request receives"""

from __future__ import annotations

from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from ..models import AgentRequest

# 知识片段的规则主题词表，知识卡条目的 topics 只能取这些值；选择结果也按这个顺序排列
TOPICS = (
    "BATTERY",
    "LIQUID",
    "ALCOHOL",
    "FIRE",
    "SHARP",
    "BAGGAGE",
    "CHILD",
    "INFANT_FOOD",
    "MEDICAL",
    "PREGNANCY",
    "MOBILITY",
    "CAMPING",
    "SPORTS",
)

# 每次出行都可能涉及的主题；行李额度只有航司条目，未选航司时自然选不到
RESIDENT_TOPICS = {
    "AIR": ("BATTERY", "LIQUID", "ALCOHOL", "FIRE", "SHARP", "BAGGAGE"),
    "TRAIN": ("BATTERY", "LIQUID", "ALCOHOL", "FIRE", "SHARP"),
    "CAR": (),
}

# 每个枚举值都必须显式登记；没有对应规则主题的值写空元组
SPECIAL_NEED_TOPICS = {
    "PREGNANCY": ("PREGNANCY",),
    "CHRONIC_MEDICATION": ("MEDICAL",),
    "LIMITED_MOBILITY": ("MOBILITY",),
    "MENSTRUAL_CARE": (),
}
ACTIVITY_TOPICS = {
    "BEACH": (),
    "HIKING": ("CAMPING",),
    "SNOW": ("SPORTS",),
    "PHOTOGRAPHY": (),
}
ACCOMMODATION_TOPICS = {
    "HOTEL": (),
    "RENTAL": (),
    "RELATIVES": (),
    "CAMPSITE": ("CAMPING",),
}


def request_topics(request: AgentRequest) -> list[str]:
    """Topics whose entries this request receives, in TOPICS order; CAR gets none"""
    if request.transportation == "CAR":
        return []
    selected = set(RESIDENT_TOPICS[request.transportation])
    if request.child_count > 0 or request.infant_count > 0:
        selected.add("CHILD")
    if request.infant_count > 0:
        selected.add("INFANT_FOOD")
    for need in request.special_needs:
        selected.update(SPECIAL_NEED_TOPICS[need])
    for tag in request.activity_tags:
        selected.update(ACTIVITY_TOPICS[tag])
    if request.accommodation:
        selected.update(ACCOMMODATION_TOPICS[request.accommodation])
    return [topic for topic in TOPICS if topic in selected]
