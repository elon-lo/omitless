"""Pydantic contract models shared by the API boundary, workflow, and external clients"""

from __future__ import annotations

import logging
import operator
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta, timezone
from typing import Annotated, Any, Generic, Literal, TypedDict, TypeVar, get_args
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator

logger = logging.getLogger(__name__)


Transportation = Literal["AIR", "TRAIN", "CAR"]
Airline = Literal["CA", "MU", "CZ", "HU", "9C", "3U", "ZH", "MF", "SC"]
TripPurpose = Literal["TOURISM", "BUSINESS", "VISITING"]
ActivityTag = Literal["BEACH", "HIKING", "SNOW", "PHOTOGRAPHY"]
SpecialNeed = Literal["PREGNANCY", "CHRONIC_MEDICATION", "LIMITED_MOBILITY", "MENSTRUAL_CARE"]
Accommodation = Literal["HOTEL", "RENTAL", "RELATIVES", "CAMPSITE"]
BaggageMode = Literal["CHECKED", "CARRY_ON_ONLY"]
Section = Literal["ESSENTIAL_CARRY", "WEARABLE", "IN_LUGGAGE"]
# 物品类别与适用人群的取值与 contracts/vocabulary.json 一致
ItemCategory = Literal[
    "ID_CARD", "WALLET", "PAYMENT_CARD", "CASH", "SMARTPHONE", "LAPTOP", "CHARGER", "POWERBANK",
    "CAMERA", "HEADPHONES", "WATCH", "OUTERWEAR", "TOP", "PANTS", "FOOTWEAR", "HAT", "GLASSES",
    "TOILETRIES", "SKINCARE", "TISSUE_WIPES", "GROOMING", "MEDICINE", "PROTECTION", "HEALTH_CARE",
    "WATER_BOTTLE", "SNACK_FOOD", "UTENSILS", "UMBRELLA", "CAMPING", "LIGHTING", "BABY_CARE",
    "STATIONERY", "KEY", "BACKPACK", "LUGGAGE", "BICYCLE", "OTHER",
]
ItemAudience = Literal["ALL", "ADULT", "CHILD", "INFANT", "ELDERLY"]


class ContractModel(BaseModel):
    """Base contract model forbidding unknown fields and allowing alias population"""

    model_config = ConfigDict(populate_by_name=True, extra="forbid")


class CityInfo(ContractModel):
    """City information carrying the administrative code, display name and QWeather location id"""

    code: str = Field(min_length=1, max_length=16)
    name: str = Field(min_length=1, max_length=64)
    location_id: str = Field(alias="locationId", min_length=1, max_length=16)


class GenerateRequest(ContractModel):
    """Validated travel request for generating a packing plan"""

    departure_city: CityInfo = Field(alias="departureCity")
    destination_city: CityInfo = Field(alias="destinationCity")
    trip_purpose: TripPurpose = Field(alias="tripPurpose")
    adult_count: int = Field(alias="adultCount", ge=0)
    # 儿童指 2–14 周岁，婴儿指未满 2 周岁
    child_count: int = Field(alias="childCount", ge=0)
    infant_count: int = Field(alias="infantCount", ge=0)
    elderly_count: int = Field(alias="elderlyCount", ge=0)
    start_date: date = Field(alias="startDate")
    travel_days: int = Field(alias="travelDays", ge=1, le=30)
    transportation: Transportation
    # 航空出行可不选航司，为空时只适用民航统一规则
    airline: Airline | None = None
    baggage_mode: BaggageMode | None = Field(default=None, alias="baggageMode")
    accommodation: Accommodation | None = None
    activity_tags: list[ActivityTag] = Field(
        default_factory=list, alias="activityTags", max_length=4,
    )
    special_needs: list[SpecialNeed] = Field(default_factory=list, alias="specialNeeds")
    note: str | None = Field(default=None, max_length=200)


class AgentRequest(GenerateRequest):
    """Internal agent request extending the travel request with a correlation id"""

    request_id: UUID = Field(alias="requestId")
    destination_latitude: float = Field(alias="destinationLatitude", ge=-90, le=90)
    destination_longitude: float = Field(alias="destinationLongitude", ge=-180, le=180)


class Citation(ContractModel):
    """Citation pointing at an official knowledge chunk retrieved this request"""

    source_id: str = Field(alias="sourceId", min_length=1)
    title: str = Field(min_length=1)
    source_url: str = Field(alias="sourceUrl", pattern=r"^https://")
    section: str | None = None
    article: str | None = None
    page: str | None = None


class ItemBase(ContractModel):
    """Packing item fields shared by the model's reply and the final plan"""

    section: Section
    name: str = Field(min_length=1, max_length=80)
    category: ItemCategory = "OTHER"
    quantity: int = Field(ge=1, le=99)
    recommendation_note: str | None = Field(
        default=None, alias="recommendationNote", max_length=600,
    )
    audience: list[ItemAudience] = Field(min_length=1)


class ModelItem(ItemBase):
    """Packing item as the model writes it; citations name selected entries by sourceId"""

    citations: list[str] = Field(default_factory=list)

    @field_validator("category", mode="before")
    @classmethod
    def normalize_category(cls, value: Any) -> Any:
        """Use the generic icon for model-invented categories, keeping other fields strict"""
        # 模型自造图标类别不值得重生成整份清单，对外 RecommendationItem 仍只接受契约取值
        if isinstance(value, str) and value not in get_args(ItemCategory):
            logger.warning(
                "模型物品类别不在契约中，已使用通用类别 category=%r fallback=OTHER", value[:40],
            )
            return "OTHER"
        return value


class RecommendationItem(ItemBase):
    """Single packing item in a generated recommendation"""

    citations: list[Citation] = Field(default_factory=list)


class NoticeBase(ContractModel):
    """Compliance reminder fields shared by the model's reply and the final plan"""

    title: str = Field(min_length=1, max_length=30)
    text: str = Field(min_length=1, max_length=500)


class ModelNotice(NoticeBase):
    """Compliance reminder as the model writes it; citations name selected entries by sourceId"""

    citations: list[str] = Field(default_factory=list)


class ComplianceNotice(NoticeBase):
    """Compliance reminder with a topic title, backed by official citations

    verified is False when the model's text failed the numeric check and was replaced by a
    fixed pointer to the cited text; plans saved before the field existed read as verified
    """

    citations: list[Citation] = Field(default_factory=list)
    verified: bool = True


class Source(ContractModel):
    """Official source metadata attached to the generated plan"""

    source_id: str = Field(alias="sourceId", min_length=1)
    title: str = Field(min_length=1)
    authority: str = Field(min_length=1)
    transportation: str = Field(min_length=1)
    carrier_code: str | None = Field(default=None, alias="carrierCode")
    source_url: str = Field(alias="sourceUrl", pattern=r"^https://")
    document_version: str | None = Field(default=None, alias="documentVersion")
    reviewed_at: date | None = Field(default=None, alias="reviewedAt")
    # 片段的官方原文，供核验弹窗展示；早期计划的来源没有这个字段
    excerpt: str | None = None


BUSINESS_TIMEZONE = timezone(timedelta(hours=8), name="Asia/Shanghai")

WeatherPartStatus = Literal["SUCCESS", "UNAVAILABLE"]
WeatherValue = TypeVar("WeatherValue")


class WeatherPart(ContractModel, Generic[WeatherValue]):
    """Status envelope of one weather endpoint; one failed endpoint never hides the other"""

    status: WeatherPartStatus = "UNAVAILABLE"
    data: list[WeatherValue] = Field(default_factory=list)


class DailyWeather(ContractModel):
    """One trip day of the daily forecast, with daytime and nighttime flattened"""

    date: date
    condition_day: str | None = Field(default=None, alias="conditionDay")
    condition_night: str | None = Field(default=None, alias="conditionNight")
    temp_min: float | None = Field(default=None, alias="tempMin")
    temp_max: float | None = Field(default=None, alias="tempMax")
    precipitation_mm: float | None = Field(default=None, alias="precipitationMm")
    precipitation_probability: float | None = Field(
        default=None, alias="precipitationProbability",
    )
    uv_index_max: float | None = Field(default=None, alias="uvIndexMax")


class WeatherAlert(ContractModel):
    """Official weather alert overlapping the trip, or with incomplete timing"""

    id: str
    title: str
    severity: str | None = None
    color: str | None = None
    description: str | None = None
    instruction: str | None = None
    effective_at: datetime | None = Field(default=None, alias="effectiveAt")
    expires_at: datetime | None = Field(default=None, alias="expiresAt")


class WeatherContext(ContractModel):
    """Destination weather snapshot; the model and the page read the same content"""

    schema_version: Literal[3] = Field(default=3, alias="schemaVersion")
    provider: str = "qweather"
    daily: WeatherPart[DailyWeather] = Field(default_factory=WeatherPart[DailyWeather])
    alerts: WeatherPart[WeatherAlert] = Field(default_factory=WeatherPart[WeatherAlert])

    @property
    def available(self) -> bool:
        """Whether at least one endpoint succeeded"""
        return "SUCCESS" in (self.daily.status, self.alerts.status)


class ModelOutput(ContractModel):
    """The only fields the LLM may write; system fields fail validation as unknown keys

    Citations are sourceIds of the selected entries; the graph builds the citation objects
    """

    items: list[ModelItem] = Field(default_factory=list)
    compliance_notices: list[ModelNotice] = Field(
        default_factory=list, alias="complianceNotices"
    )
    packing_tips: list[str] = Field(default_factory=list, alias="packingTips")


class RecommendationOutput(ContractModel):
    """Final recommendation payload streamed back to the Java service

    The graph builds every citation from the selected entries and fills weather, sources,
    degradationCodes and generationMeta from the workflow context, so the model cannot
    forge them
    """

    items: list[RecommendationItem] = Field(default_factory=list)
    compliance_notices: list[ComplianceNotice] = Field(
        default_factory=list, alias="complianceNotices"
    )
    packing_tips: list[str] = Field(default_factory=list, alias="packingTips")
    weather: WeatherContext | None = None
    sources: list[Source] = Field(default_factory=list)
    degradation_codes: list[str] = Field(default_factory=list, alias="degradationCodes")
    generation_meta: dict[str, Any] = Field(default_factory=dict, alias="generationMeta")


@dataclass
class Generation:
    """One validated model reply with the usage reported by the API

    Attributes:
        output: Fields parsed from the model's JSON
        model: Model name that served the request
        input_tokens: Prompt tokens, or None when the API omitted usage
        output_tokens: Completion tokens, or None when the API omitted usage
        duration_ms: Wall time of the call
    """

    output: ModelOutput
    model: str
    input_tokens: int | None = None
    output_tokens: int | None = None
    duration_ms: int = 0


@dataclass
class KnowledgeChunk:
    """Retrieved and normalized knowledge chunk for compliance checking

    Attributes:
        source_id: Unique identifier of the knowledge chunk
        title: Document title
        content: Textual content of the chunk
        source_url: HTTPS official URL for citation verification
        authority: Authoritative issuing body
        transportation: Transportation mode (e.g. AIR, TRAIN)
        carrier_code: Airline carrier code if airline-specific
        section: Section designation in source doc
        article: Specific article reference
        page: Page reference
        document_version: Version identifier
        effective_from: Effective date string
        effective_to: Actual expiration date, or None for indefinite validity
        review_due: Next manual review date
        reviewed_at: Date of verification
        review_status: Review approval status
        source_hash: Fingerprint of the reviewed source snapshot
        topics: Rule topics the entry covers, from retrieval.topics.TOPICS
        document_id: Id of the knowledge card the entry belongs to
        position: Order of the entry in the corpus, files by name then entries in file order
    """

    source_id: str
    title: str
    content: str
    source_url: str
    authority: str = ""
    transportation: str = ""
    carrier_code: str | None = None
    section: str | None = None
    article: str | None = None
    page: str | None = None
    document_version: str | None = None
    effective_from: str | None = None
    effective_to: str | None = None
    review_due: str | None = None
    reviewed_at: str | None = None
    review_status: str = "approved"
    source_hash: str | None = None
    topics: list[str] = field(default_factory=list)
    document_id: str = ""
    position: int = 0

    def citation(self) -> Citation:
        """Construct Citation contract object from current chunk metadata"""
        return Citation(
            sourceId=self.source_id,
            title=self.title,
            sourceUrl=self.source_url,
            section=self.section,
            article=self.article,
            page=self.page,
        )

    def source(self) -> Source:
        """Construct Source contract object from current chunk metadata"""
        return Source(
            sourceId=self.source_id,
            title=self.title,
            authority=self.authority or "官方规则",
            transportation=self.transportation or "AIR",
            carrierCode=self.carrier_code or None,
            sourceUrl=self.source_url,
            documentVersion=self.document_version,
            reviewedAt=self.reviewed_at,
            excerpt=self.content,
        )


class KnowledgeUnavailable(RuntimeError):
    """Raised when no valid official rules can be retrieved for high-risk transport"""

    code = "KNOWLEDGE_UNAVAILABLE"


class GuardrailFailure(RuntimeError):
    """Raised when generated recommendations violate safety or compliance guardrails"""

    code = "OUTPUT_INVALID"


class OutputTruncated(RuntimeError):
    """Raised when the reply hits max_tokens; a repair under the same limit is cut too"""


class ProgressEvent(TypedDict):
    """Stage update the graph streams to the API, which forwards it as an SSE progress event"""

    stage: str
    message: str


class AgentState(TypedDict, total=False):
    """Workflow state; holds only serializable data so a checkpointer can persist it

    Dependencies travel in the runtime context, progress in the stream writer, and
    cancellation cancels the task running the graph

    Attributes:
        attempts: Generation calls made so far, the repair included
        last_error: Why the latest attempt failed generation or the guardrail, or None
            once an attempt passes; the next attempt sends it to the model as the repair hint
    """

    request: AgentRequest
    weather: WeatherContext | None
    chunks: list[KnowledgeChunk]
    output: RecommendationOutput | None
    degradation_codes: Annotated[list[str], operator.add]
    attempts: int
    last_error: str | None
