"""Deterministic providers for recommendation tests"""

from __future__ import annotations

from dataclasses import dataclass, field

from omitless_agent.models import (
    AgentRequest,
    DailyWeather,
    Generation,
    KnowledgeChunk,
    ModelItem,
    ModelNotice,
    ModelOutput,
    WeatherAlert,
    WeatherContext,
    WeatherPart,
)
from omitless_agent.retrieval.topics import request_topics


@dataclass
class FakeWeather:
    """Mock weather service provider for testing"""

    failures_before_success: int = 0
    calls: int = 0

    async def start(self) -> None:
        """No shared resources to open"""

    async def aclose(self) -> None:
        """No shared resources to release"""

    async def fetch(self, request: AgentRequest) -> WeatherContext:
        """Return simulated weather, raising RuntimeError for the configured initial failures"""
        self.calls += 1
        if self.calls <= self.failures_before_success:
            raise RuntimeError("weather unavailable")
        return WeatherContext(
            daily=WeatherPart[DailyWeather](status="SUCCESS", data=[DailyWeather(
                date=request.start_date, conditionDay="晴", tempMin=18, tempMax=26,
            )]),
            alerts=WeatherPart[WeatherAlert](status="SUCCESS"),
        )


@dataclass
class FakeRetriever:
    """Mock knowledge retriever returning preset chunks"""

    chunks: list[KnowledgeChunk] = field(default_factory=list)
    calls: int = 0

    async def ensure_ready(self) -> None:
        """Preset chunks need no collection"""

    def close(self) -> None:
        """No connection to close"""

    async def retrieve(self, request: AgentRequest) -> list[KnowledgeChunk]:
        """Return preset chunks sharing the request's transportation and a topic, none for CAR"""
        self.calls += 1
        topics = set(request_topics(request))
        return [
            chunk for chunk in self.chunks
            if chunk.transportation == request.transportation and topics & set(chunk.topics)
        ]


TRAVELER_GROUPS = (
    ("ADULT", "adult_count"), ("CHILD", "child_count"),
    ("INFANT", "infant_count"), ("ELDERLY", "elderly_count"),
)
EVERYONE = ("ADULT", "CHILD", "INFANT", "ELDERLY")
GUARDIANS = ("ADULT", "ELDERLY")
WEARERS = ("ADULT", "CHILD", "ELDERLY")


class FakeGenerator:
    """Deterministic sample plan for agent tests

    Quantities follow the travelers and trip days so the plan reads like a real one.
    Items avoid restricted categories, keep identity documents and power banks in the
    carry-on section, mention 3C on a flight's power bank and name special-need items with
    the hard rules' aliases, so the hard rules normally record no adjustments
    """

    def __init__(self, invalid_first: bool = False) -> None:
        """Optionally leave the first generation's compliance notice without citations"""
        self.calls = 0
        self.invalid_first = invalid_first

    async def generate(
        self,
        request: AgentRequest,
        weather: WeatherContext | None,
        chunks: list[KnowledgeChunk],
        repair: str | None = None,
    ) -> Generation:
        """Return a sample plan sized to the request"""
        self.calls += 1
        citations = [chunks[0].source_id] if chunks else []
        notices: list[ModelNotice] = []
        if request.transportation in {"AIR", "TRAIN"}:
            cites = [] if self.invalid_first and repair is None else citations
            basis = f"《{chunks[0].title}》" if chunks else "官方规则"
            notices.append(
                ModelNotice(
                    title="禁止和限制携带物品核对",
                    text=f"出发前请对照{basis}核对禁止和限制携带的物品，以承运人和官方最新发布为准。",
                    citations=cites,
                )
            )
        output = ModelOutput(
            items=self._items(request),
            complianceNotices=notices,
            packingTips=["证件、药品和充电宝放在随身包里，途中方便取用。"],
        )
        return Generation(output=output, model="fake", input_tokens=0, output_tokens=0)

    @staticmethod
    def _items(request: AgentRequest) -> list[ModelItem]:
        present = [label for label, field in TRAVELER_GROUPS if getattr(request, field) > 0]
        guardians = request.adult_count + request.elderly_count
        wearers = guardians + request.child_count
        days = request.travel_days
        laundry = request.accommodation in {"RENTAL", "RELATIVES"}
        rotation = max(1, min(days - 1, 2 if laundry else 3))
        lead = "ADULT" if request.adult_count else "ELDERLY"
        items: list[ModelItem] = []

        def add(section: str, name: str, category: str, quantity: int,
                groups: tuple[str, ...], note: str | None = None) -> None:
            chosen = [group for group in present if group in groups]
            items.append(ModelItem(
                section=section, name=name, category=category, quantity=min(99, quantity),
                audience=["ALL"] if chosen == present else chosen,
                recommendationNote=note,
            ))

        id_note = "每位成人或老人各1张，用于实名核验"
        minors = [
            label for group, label in (("CHILD", "儿童"), ("INFANT", "婴儿")) if group in present
        ]
        if request.transportation == "CAR":
            id_note = "每位成人或老人各1张，用于住宿登记等身份核验"
        add("ESSENTIAL_CARRY", "身份证", "ID_CARD", guardians, GUARDIANS, id_note)
        if request.transportation == "CAR":
            add("ESSENTIAL_CARRY", "驾驶证", "ID_CARD", 1, GUARDIANS, "驾车人随身携带")
        # 与提示词一致：飞机、火车同行的儿童和婴儿单独列出本人证件
        if request.transportation != "CAR" and minors:
            add("ESSENTIAL_CARRY", f"{'、'.join(minors)}有效身份证件", "ID_CARD",
                request.child_count + request.infant_count, ("CHILD", "INFANT"),
                "户口簿、身份证或出生医学证明，用于实名核验")
        add("ESSENTIAL_CARRY", "手机", "SMARTPHONE", guardians, GUARDIANS)
        power_bank_note = "全组共享补电，按每两位成人或老人1个估算"
        if request.transportation == "AIR":
            power_bank_note += "，选有 3C 标识的充电宝"
        add("ESSENTIAL_CARRY", "充电宝", "POWERBANK", (guardians + 1) // 2, GUARDIANS,
            power_bank_note)
        add("ESSENTIAL_CARRY", "充电器", "CHARGER", (guardians + 1) // 2, GUARDIANS)
        add("ESSENTIAL_CARRY", "纸巾湿巾", "TISSUE_WIPES",
            (wearers + request.infant_count + 1) // 2, EVERYONE)
        add(
            "ESSENTIAL_CARRY", "常用药品", "MEDICINE", 1, EVERYONE,
            "感冒药、肠胃药和创可贴等，选小包装",
        )
        if request.infant_count:
            add("ESSENTIAL_CARRY", "纸尿裤", "BABY_CARE", request.infant_count * 6, ("INFANT",),
                "随身备途中用量，行程中按需补充")
        if request.trip_purpose == "BUSINESS":
            add("ESSENTIAL_CARRY", "笔记本电脑", "LAPTOP", 1, (lead,))
        if "PHOTOGRAPHY" in request.activity_tags:
            add("ESSENTIAL_CARRY", "相机", "CAMERA", 1, (lead,))
        # 名称与硬规则必带物品的匹配词一致，选了特殊需求也不触发补入
        if "CHRONIC_MEDICATION" in request.special_needs:
            add("ESSENTIAL_CARRY", "长期用药", "MEDICINE", 1, EVERYONE, "按行程天数加两三天备用量")
        if "PREGNANCY" in request.special_needs:
            add("ESSENTIAL_CARRY", "产检资料", "OTHER", 1, (lead,))
        if "LIMITED_MOBILITY" in request.special_needs:
            add("ESSENTIAL_CARRY", "折叠手杖", "HEALTH_CARE", 1, EVERYONE)

        add("WEARABLE", "外套", "OUTERWEAR", wearers, WEARERS, "出发当天穿着，应对交通工具内的空调")
        footwear = "徒步鞋" if "HIKING" in request.activity_tags else "舒适步行鞋"
        add("WEARABLE", footwear, "FOOTWEAR", wearers, WEARERS)
        if "SNOW" in request.activity_tags:
            add("WEARABLE", "保暖手套", "OTHER", wearers, WEARERS)

        top_note = f"按每人{rotation}件周转估算"
        if laundry:
            top_note += "，住处可洗衣；没有洗衣条件时需增加"
        add("IN_LUGGAGE", "上衣", "TOP", wearers * rotation, WEARERS, top_note)
        add("IN_LUGGAGE", "裤装", "PANTS", wearers * max(1, min(days // 2, 2)), WEARERS)
        add("IN_LUGGAGE", "内衣裤", "OTHER", wearers * rotation, WEARERS)
        add("IN_LUGGAGE", "袜子", "FOOTWEAR", wearers * rotation, WEARERS)
        add(
            "IN_LUGGAGE", "洗漱用品", "TOILETRIES", 1, EVERYONE,
            "住处不一定提供一次性洗漱用品，牙刷按人准备",
        )
        add("IN_LUGGAGE", "防晒霜", "SKINCARE", 1, EVERYONE)
        if request.infant_count:
            add(
                "IN_LUGGAGE", "婴儿衣物", "TOP", request.infant_count * min(days * 2, 6),
                ("INFANT",), "婴儿容易弄脏衣物，按每天约2套周转估算",
            )
        if "BEACH" in request.activity_tags:
            add("IN_LUGGAGE", "泳衣", "TOP", wearers, WEARERS)
        if "MENSTRUAL_CARE" in request.special_needs:
            add("IN_LUGGAGE", "卫生巾", "OTHER", 1, (lead,))
        if request.trip_purpose == "VISITING":
            add("IN_LUGGAGE", "伴手礼", "OTHER", 1, EVERYONE)
        if request.accommodation == "CAMPSITE":
            add("IN_LUGGAGE", "睡袋", "CAMPING", wearers, WEARERS)
        return items
