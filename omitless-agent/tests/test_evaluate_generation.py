import json
import sys
from datetime import date
from pathlib import Path
from typing import get_args

import httpx
import openai
import pytest
from qdrant_client import QdrantClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "evaluation"))

import evaluate_generation  # noqa: E402
from evaluate_generation import (  # noqa: E402
    CASES_PATH,
    SUNNY_DAY,
    RecordingGenerator,
    as_request,
    has_item,
    notice_topics,
    summarize,
)
from omitless_agent.guardrails import present_groups  # noqa: E402
from omitless_agent.models import (  # noqa: E402
    ComplianceNotice,
    DailyWeather,
    Generation,
    ItemCategory,
    ModelOutput,
    RecommendationItem,
    RecommendationOutput,
)
from omitless_agent.retrieval.search import QdrantRetriever  # noqa: E402
from omitless_agent.retrieval.topics import TOPICS  # noqa: E402

GOLD = json.loads(CASES_PATH.read_text(encoding="utf-8"))


def test_gold_trips_are_valid_requests_with_known_topics():
    for case in GOLD["cases"]:
        request = as_request(case)
        assert set(case["expected_topics"]) <= set(TOPICS), case["id"]
        if request.transportation == "CAR":
            assert case["expected_topics"] == []


def test_expected_items_are_defined_for_the_trip():
    definitions = GOLD["items"]
    for case in GOLD["cases"]:
        request = as_request(case)
        assert case["expected_items"], case["id"]
        for name in case["expected_items"]:
            definition = definitions[name]
            assert definition.get("aliases") or definition.get("categories"), name
            assert set(definition.get("categories", [])) <= set(get_args(ItemCategory)), name
            audience = definition.get("audience")
            assert audience is None or audience in present_groups(request), (case["id"], name)
        DailyWeather(date=date(2026, 10, 20), **{**SUNNY_DAY, **case.get("weather", {})})


@pytest.mark.asyncio
async def test_expected_topics_are_selected_from_the_published_cards():
    retriever = QdrantRetriever(client=QdrantClient(":memory:"))
    await retriever.ensure_ready()
    try:
        for case in GOLD["cases"]:
            chunks = await retriever.retrieve(as_request(case))
            selected = {topic for chunk in chunks for topic in chunk.topics}
            assert set(case["expected_topics"]) <= selected, case["id"]
    finally:
        retriever.close()


def item(name, category="OTHER", audience=("ALL",)):
    return RecommendationItem(
        section="ESSENTIAL_CARRY", name=name, category=category, quantity=1,
        audience=list(audience),
    )


def test_item_matches_by_alias_or_category_unless_excluded():
    definition = {"categories": ["ID_CARD"], "aliases": ["证件"], "excluded": ["证件袋"]}
    assert has_item([item("户口簿复印件和证件")], definition)
    assert has_item([item("出生医学证明", category="ID_CARD")], definition)
    assert not has_item([item("防水证件袋")], definition)


def test_item_audience_is_covered_by_naming_it_or_all():
    definition = {"aliases": ["证件"], "audience": "CHILD"}
    assert has_item([item("身份证件")], definition)
    assert has_item([item("儿童证件", audience=("CHILD", "INFANT"))], definition)
    assert not has_item([item("身份证件", audience=("ADULT",))], definition)


def test_notice_topics_come_from_the_entries_verified_notices_cite():
    citation = {"sourceId": "rule-1", "title": "规则", "sourceUrl": "https://example.com"}
    degraded = {**citation, "sourceId": "rule-2"}
    output = RecommendationOutput(complianceNotices=[
        ComplianceNotice(title="充电宝", text="随身携带", citations=[citation]),
        ComplianceNotice(title="其他", text="以官方为准", citations=[]),
        ComplianceNotice(title="刀具", text="请查看原文", citations=[degraded], verified=False),
    ])
    topics = {"rule-1": ["LIQUID", "BATTERY"], "rule-2": ["SHARP"]}
    assert notice_topics(output, topics) == ["BATTERY", "LIQUID"]


def row(**fields):
    return {
        "id": "air-ca", "expected_topics": ["BATTERY"], "expected_items": ["身份证件", "泳衣"],
        "wall_ms": 1000, "calls": 1, "repair_reasons": [], "rate_limit_retries": 0,
        "connection_retries": 0,
        "numeric_failures": 0, "error": None, "missing_topics": [], "missing_items": [],
        "model_missing_items": [], "notice_count": 0, "meta": {}, "removed_note_sentences": 0,
        "dropped_notices": [], "degraded_notices": 0, **fields,
    }


def test_summary_counts_dropped_notices_and_their_numeric_failures():
    summary = summarize([row(
        removed_note_sentences=1,
        dropped_notices=[
            "合规提醒「充电宝」中的数字 3 在所引官方原文中找不到，数字、单位和条件须照抄原文",
        ],
        degraded_notices=1,
    )])
    assert (summary["dropped_notices"], summary["numeric_failure_trips"]) == (1, 1)
    assert summary["degraded_notices"] == 1
    assert summary["trips_with_removed_note_sentences"] == 1


def test_summary_separates_model_and_final_item_recall():
    summary = summarize([
        row(model_missing_items=["身份证件", "泳衣"], missing_items=["泳衣"]),
        row(id="air-cz", rate_limit_retries=1),
        row(id="air-mu", error="RateLimitError: 429", calls=2, rate_limit_retries=2),
    ])
    assert (summary["model_item_recall"], summary["item_recall"]) == (0.5, 0.75)
    assert summary["missed_items"] == {"泳衣": 1}
    assert summary["model_missed_items"] == {"身份证件": 1, "泳衣": 1}
    assert (summary["passed"], summary["rate_limit_retries"]) == (1, 3)


class FlakyGenerator:
    """Raises the queued errors first, then returns an empty plan"""

    def __init__(self, *errors):
        self.errors = list(errors)
        self.model = "fake"

    async def generate(self, request, weather, chunks, repair=None):
        if self.errors:
            raise self.errors.pop(0)
        return Generation(output=ModelOutput(), model=self.model)


ENDPOINT = httpx.Request("POST", "https://api.example.com/chat/completions")


@pytest.mark.asyncio
async def test_endpoint_errors_are_retried_once_without_using_the_repair(monkeypatch):
    monkeypatch.setattr(evaluate_generation, "RATE_LIMIT_WAIT_SECONDS", 0)
    request = as_request(GOLD["cases"][0])
    rate_limited = openai.RateLimitError(
        "429", response=httpx.Response(429, request=ENDPOINT), body=None,
    )
    for error, retries in (
        (openai.APIConnectionError(request=ENDPOINT), (1, 0)), (rate_limited, (0, 1)),
    ):
        recorder = RecordingGenerator(FlakyGenerator(error))
        await recorder.generate(request, None, [])
        [call] = recorder.calls[str(request.request_id)]
        assert (call["connection_retries"], call["rate_limit_retries"]) == retries


@pytest.mark.asyncio
async def test_a_second_endpoint_error_reaches_the_graph():
    recorder = RecordingGenerator(FlakyGenerator(
        openai.APIConnectionError(request=ENDPOINT), openai.APIConnectionError(request=ENDPOINT),
    ))
    with pytest.raises(openai.APIConnectionError):
        await recorder.generate(as_request(GOLD["cases"][0]), None, [])


@pytest.mark.asyncio
async def test_timeouts_reach_the_graph():
    recorder = RecordingGenerator(FlakyGenerator(openai.APITimeoutError(request=ENDPOINT)))
    with pytest.raises(openai.APITimeoutError):
        await recorder.generate(as_request(GOLD["cases"][0]), None, [])
