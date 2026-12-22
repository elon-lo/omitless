"""Generation quality evaluation with the real model, thinking mode on and off

Runs every gold trip through the full workflow (rule selection, generation, guardrails
with one repair, hard rules and item citations) against the DeepSeek endpoint configured
in .env, once with thinking enabled and once with it disabled (the DeepSeek thinking
parameter, overriding OMITLESS_LLM_EXTRA_BODY). The env mode keeps OMITLESS_LLM_EXTRA_BODY
as configured, for endpoints that are not DeepSeek. A 403 stops all further model calls.
Weather is a fixed sunny snapshot, which a trip may override day by day, so both modes see
the same input. The rule collection is built in an in-memory Qdrant, so no Qdrant server
is needed

Checks whether the notices cover each trip's expected rule topics, whether the plan holds
the items the trip's input calls for (recall of the model's own output and of the final
list after the hard rules), how often the numeric faithfulness guardrail and repairs fire,
how many notices are degraded or dropped and note sentences removed, and the tokens and time
each mode spends. Topic coverage counts verified notices only. --min-interval spaces model
calls for a rate-limited endpoint; a rate limit error is retried once after a minute and a
dropped connection once right away, so neither uses up the graph's single repair; the waits
are left out of the trip times. A degraded or dropped notice is reported with the text and
citations the model wrote
"""

from __future__ import annotations

import argparse
import asyncio
import json
import statistics
import sys
import time
import uuid
from collections import Counter
from datetime import timedelta
from pathlib import Path

EVALUATION_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(EVALUATION_DIR.parent))

import openai  # noqa: E402
from qdrant_client import QdrantClient  # noqa: E402

from omitless_agent.agent import RecommendationAgent  # noqa: E402
from omitless_agent.guardrails import ItemMatcher  # noqa: E402
from omitless_agent.llm import LlmGenerator  # noqa: E402
from omitless_agent.models import (  # noqa: E402
    AgentRequest,
    DailyWeather,
    Generation,
    ItemBase,
    KnowledgeChunk,
    RecommendationOutput,
    WeatherAlert,
    WeatherContext,
    WeatherPart,
)
from omitless_agent.retrieval.knowledge import chunk_documents, load_documents, today_cn  # noqa: E402
from omitless_agent.retrieval.search import QdrantRetriever  # noqa: E402
from omitless_agent.settings import load_settings  # noqa: E402

CASES_PATH = EVALUATION_DIR / "generation-cases.json"
REPORT_PATH = EVALUATION_DIR / "generation-report.json"
# 每种模式对应的 DeepSeek 思考参数，覆盖 OMITLESS_LLM_EXTRA_BODY；env 不覆盖，按 .env 原样评测
MODES = {
    "thinking": {"thinking": {"type": "enabled"}},
    "no_thinking": {"thinking": {"type": "disabled"}},
    "env": None,
}
NUMERIC_FAILURE = "在所引官方原文中找不到"
# 端点限流后等这么久再重试一次
RATE_LIMIT_WAIT_SECONDS = 60
# 默认的晴天，用例的 weather 按 DailyWeather 别名逐项覆盖
SUNNY_DAY = {
    "conditionDay": "晴", "conditionNight": "多云", "tempMin": 18, "tempMax": 27,
    "precipitationMm": 0, "precipitationProbability": 0.1, "uvIndexMax": 6,
}


class FixedWeather:
    """Same forecast for every trip day, so both modes get identical input

    A trip registers its overrides by request id; trips without overrides get the sunny day
    """

    def __init__(self) -> None:
        """Start with no overrides"""
        self.overrides: dict[str, dict] = {}

    async def start(self) -> None:
        """No shared resources to open"""

    async def aclose(self) -> None:
        """No shared resources to release"""

    async def fetch(self, request: AgentRequest) -> WeatherContext:
        """Return a forecast covering the whole trip without alerts"""
        day = {**SUNNY_DAY, **self.overrides.get(str(request.request_id), {})}
        days = [
            DailyWeather(date=request.start_date + timedelta(days=offset), **day)
            for offset in range(request.travel_days)
        ]
        return WeatherContext(
            daily=WeatherPart[DailyWeather](status="SUCCESS", data=days),
            alerts=WeatherPart[WeatherAlert](status="SUCCESS"),
        )


class RecordingGenerator:
    """Delegates to the real generator and records every call's repair hint, output and usage

    Call starts are at least min_interval seconds apart even under concurrency. A rate limit
    error is retried once after RATE_LIMIT_WAIT_SECONDS, and a dropped connection once right
    away; only a second failure reaches the graph. Timeouts are not retried, since they show
    how the model behaves. Both waits are added up per request so the trip time can leave
    them out
    """

    def __init__(self, generator: LlmGenerator, min_interval: float = 0) -> None:
        """Wrap a configured generator"""
        self.generator = generator
        self.min_interval = min_interval
        self.calls: dict[str, list[dict]] = {}
        self.waited: dict[str, float] = {}
        self._lock = asyncio.Lock()
        self._next_start = 0.0
        self.aborted = False

    async def generate(
        self,
        request: AgentRequest,
        weather: WeatherContext | None,
        chunks: list[KnowledgeChunk],
        repair: str | None = None,
    ) -> Generation:
        """Call the model, keeping the repair hint that explains the previous failure"""
        request_id = str(request.request_id)
        record: dict = {"repair": repair, "rate_limit_retries": 0, "connection_retries": 0}
        self.calls.setdefault(request_id, []).append(record)
        try:
            await self._wait_turn(request_id)
            generation = await self.generator.generate(request, weather, chunks, repair)
        except openai.PermissionDeniedError:
            # 403 可能是中转站封禁，之后不再发出任何请求
            self.aborted = True
            print("收到 403，中止评测，不再发出请求", flush=True)
            raise
        except (openai.RateLimitError, openai.APIConnectionError) as error:
            if isinstance(error, openai.APITimeoutError):
                raise
            # 评测专用：限流和连接中断是端点问题，不该占用图里唯一一次修复，也不该算进修复统计；
            # 生产不重试
            if isinstance(error, openai.RateLimitError):
                record["rate_limit_retries"] += 1
                self._add_wait(request_id, RATE_LIMIT_WAIT_SECONDS)
                await asyncio.sleep(RATE_LIMIT_WAIT_SECONDS)
            else:
                record["connection_retries"] += 1
            await self._wait_turn(request_id)
            generation = await self.generator.generate(request, weather, chunks, repair)
        record.update(
            output=generation.output, inputTokens=generation.input_tokens,
            outputTokens=generation.output_tokens, durationMs=generation.duration_ms,
        )
        return generation

    async def _wait_turn(self, request_id: str) -> None:
        """Hold the call until min_interval has passed since the previous call started"""
        started = time.monotonic()
        async with self._lock:
            if self.aborted:
                raise RuntimeError("评测已因 403 中止")
            delay = self._next_start - time.monotonic()
            if delay > 0:
                await asyncio.sleep(delay)
            self._next_start = time.monotonic() + self.min_interval
        # 排队等锁的时间也算等待
        self._add_wait(request_id, time.monotonic() - started)

    def _add_wait(self, request_id: str, seconds: float) -> None:
        self.waited[request_id] = self.waited.get(request_id, 0) + seconds


def build_generator(extra_body: dict | None) -> LlmGenerator:
    """The production generator with the .env settings and the given thinking parameter

    None keeps OMITLESS_LLM_EXTRA_BODY from .env
    """
    settings = load_settings()
    if extra_body is not None:
        settings = settings.model_copy(update={"llm_extra_body": extra_body})
    return LlmGenerator(settings=settings)


def as_request(case: dict) -> AgentRequest:
    """Build a validated request with a fresh id from the case's trip fields"""
    return AgentRequest.model_validate({
        "requestId": str(uuid.uuid4()),
        "departureCity": {"code": "110000", "name": "北京", "locationId": "101010100"},
        "destinationCity": {"code": "460200", "name": "三亚", "locationId": "101310201"},
        "destinationLatitude": 18.25,
        "destinationLongitude": 109.51,
        "tripPurpose": "TOURISM",
        "adultCount": 1,
        "childCount": 0,
        "infantCount": 0,
        "elderlyCount": 0,
        "startDate": (today_cn() + timedelta(days=3)).isoformat(),
        "travelDays": 3,
        **case["request"],
    })


def notice_topics(output: RecommendationOutput, topics_by_id: dict[str, list[str]]) -> list[str]:
    """Rule topics of the entries the verified notices cite

    A degraded notice still cites its entries but is left out, so coverage stays comparable
    with baselines from before notices were degraded instead of dropped
    """
    return sorted({
        topic
        for notice in output.compliance_notices if notice.verified
        for citation in notice.citations
        for topic in topics_by_id.get(citation.source_id, [])
    })


def has_item(items: list[ItemBase], definition: dict) -> bool:
    """Whether an item matches the definition and, when it names an audience, covers it

    Matching is the hard rules' ItemMatcher; an audience is covered by ALL or by naming it,
    as in the minor identity document rule
    """
    matcher = ItemMatcher(
        categories=tuple(definition.get("categories", ())),
        aliases=tuple(definition.get("aliases", ())),
        excluded=tuple(definition.get("excluded", ())),
    )
    audience = definition.get("audience")
    return any(
        matcher.matches(item) and (audience is None or {"ALL", audience} & set(item.audience))
        for item in items
    )


def missing_items(items: list[ItemBase], expected: list[str], definitions: dict) -> list[str]:
    """Expected item names the list does not hold"""
    return [name for name in expected if not has_item(items, definitions[name])]


async def run_case(
    agent: RecommendationAgent,
    recorder: RecordingGenerator,
    weather: FixedWeather,
    case: dict,
    definitions: dict,
    topics_by_id: dict[str, list[str]],
    limit: asyncio.Semaphore,
) -> dict:
    """Run one trip and summarize the plan, the calls it took and any failure"""
    request = as_request(case)
    request_id = str(request.request_id)
    weather.overrides[request_id] = case.get("weather", {})
    async with limit:
        started = time.perf_counter()
        try:
            output: RecommendationOutput | None = await agent.run(request)
            error = None
        except Exception as failure:  # noqa: BLE001 评测要记录每种失败而不是中断整轮
            output, error = None, f"{type(failure).__name__}: {failure}"
        waited_ms = int(recorder.waited.get(request_id, 0) * 1000)
        wall_ms = int((time.perf_counter() - started) * 1000) - waited_ms
    calls = recorder.calls.get(request_id, [])
    repairs = [call["repair"] for call in calls if call["repair"]]
    row = {
        "id": case["id"], "expected_topics": case["expected_topics"],
        "expected_items": case["expected_items"], "wall_ms": wall_ms, "waited_ms": waited_ms,
        "calls": len(calls), "repair_reasons": repairs,
        "rate_limit_retries": sum(call["rate_limit_retries"] for call in calls),
        "connection_retries": sum(call["connection_retries"] for call in calls),
        "numeric_failures": sum(NUMERIC_FAILURE in reason for reason in repairs),
        "error": error,
    }
    if output is not None:
        covered = notice_topics(output, topics_by_id)
        # 成功时最后一次调用的输出就是被采用的那份
        model_output = calls[-1]["output"]
        model_items = model_output.items
        # 计划里只记删除原因，正文和引用从模型原始输出按标题取回，便于对照原文复核
        model_notices = {notice.title: notice for notice in model_output.compliance_notices}
        row.update(
            missing_items=missing_items(output.items, case["expected_items"], definitions),
            model_missing_items=missing_items(model_items, case["expected_items"], definitions),
            items=[
                {
                    "name": item.name, "category": item.category, "section": item.section,
                    "quantity": item.quantity, "audience": item.audience,
                }
                for item in output.items
            ],
            notice_topics=covered,
            missing_topics=[topic for topic in case["expected_topics"] if topic not in covered],
            notice_count=len(output.compliance_notices),
            notice_titles=[notice.title for notice in output.compliance_notices],
            item_count=len(output.items),
            cited_item_count=sum(bool(item.citations) for item in output.items),
            dropped_notices=[
                record["reason"] for record in output.generation_meta.get("droppedNotices", [])
            ],
            degraded_notices=sum(not notice.verified for notice in output.compliance_notices),
            dropped_notice_texts=[
                {
                    "title": record["title"], "text": model_notices[record["title"]].text,
                    "citations": model_notices[record["title"]].citations,
                }
                for record in output.generation_meta.get("droppedNotices", [])
            ],
            removed_note_sentences=len(output.generation_meta.get("removedNoteSentences", [])),
            meta=output.generation_meta,
        )
    print(
        f"{case['id']}: {'OK' if output else 'FAIL'} calls={len(calls)} wall={wall_ms}ms "
        f"missing={row.get('missing_topics')} items={row.get('missing_items')} "
        f"model_items={row.get('model_missing_items')} error={error}",
        flush=True,
    )
    return row


def numeric_failure_in(row: dict) -> bool:
    """Whether any attempt or dropped notice of the trip failed the numeric faithfulness check"""
    return (
        row["numeric_failures"] > 0
        or NUMERIC_FAILURE in (row["error"] or "")
        or any(NUMERIC_FAILURE in reason for reason in row.get("dropped_notices", []))
    )


def summarize(rows: list[dict]) -> dict:
    """Success, repair, numeric failure, topic and item coverage, tokens and time for one mode"""
    succeeded = [row for row in rows if row["error"] is None]
    expected = sum(len(row["expected_topics"]) for row in succeeded)
    missing = sum(len(row["missing_topics"]) for row in succeeded)
    expected_items = sum(len(row["expected_items"]) for row in succeeded)
    adopted = [row["meta"] for row in succeeded]

    def median(values: list) -> float | None:
        values = [value for value in values if value is not None]
        return statistics.median(values) if values else None

    def recall(field: str) -> float | None:
        if not expected_items:
            return None
        return (expected_items - sum(len(row[field]) for row in succeeded)) / expected_items

    def missed(field: str) -> dict[str, int]:
        return dict(Counter(name for row in succeeded for name in row[field]).most_common())

    return {
        "trips": len(rows),
        "succeeded": len(succeeded),
        "passed": sum(
            not row["missing_topics"] and not row["missing_items"] for row in succeeded
        ),
        "repaired": sum(row["calls"] > 1 for row in rows),
        "rate_limit_retries": sum(row["rate_limit_retries"] for row in rows),
        "connection_retries": sum(row["connection_retries"] for row in rows),
        "numeric_failure_trips": sum(numeric_failure_in(row) for row in rows),
        # 降级和删除的提醒都记在 droppedNotices 里，degraded_notices 是其中降级的条数
        "dropped_notices": sum(len(row["dropped_notices"]) for row in succeeded),
        "degraded_notices": sum(row["degraded_notices"] for row in succeeded),
        "trips_with_removed_note_sentences": sum(
            row["removed_note_sentences"] > 0 for row in succeeded
        ),
        "expected_topic_coverage": (expected - missing) / expected if expected else None,
        "trips_missing_topics": [
            {"id": row["id"], "missing": row["missing_topics"]}
            for row in succeeded if row["missing_topics"]
        ],
        "item_recall": recall("missing_items"),
        "model_item_recall": recall("model_missing_items"),
        "missed_items": missed("missing_items"),
        "model_missed_items": missed("model_missing_items"),
        "car_notices": [row["notice_count"] for row in succeeded if row["id"].startswith("car-")],
        "median_input_tokens": median([meta.get("inputTokens") for meta in adopted]),
        "median_output_tokens": median([meta.get("outputTokens") for meta in adopted]),
        "max_output_tokens": max(
            (meta.get("outputTokens") or 0 for meta in adopted), default=None,
        ),
        "median_model_ms": median([meta.get("durationMs") for meta in adopted]),
        "median_wall_ms": median([row["wall_ms"] for row in rows]),
        "max_wall_ms": max((row["wall_ms"] for row in rows), default=None),
    }


async def evaluate(
    concurrency: int, modes: list[str], only: list[str] | None, min_interval: float,
) -> dict:
    """Run the cases in each mode and return the report"""
    gold = json.loads(CASES_PATH.read_text(encoding="utf-8"))
    cases, definitions = gold["cases"], gold["items"]
    if only:
        cases = [case for case in cases if case["id"] in only]
    topics_by_id = {
        chunk.source_id: chunk.topics for chunk in chunk_documents(load_documents())
    }
    retriever = QdrantRetriever(client=QdrantClient(":memory:"))
    await retriever.ensure_ready()
    report: dict = {"date": today_cn().isoformat(), "case_count": len(cases), "modes": {}}
    try:
        for mode in modes:
            generator = build_generator(MODES[mode])
            recorder = RecordingGenerator(generator, min_interval)
            report["model"] = generator.model
            weather = FixedWeather()
            agent = RecommendationAgent(weather, retriever, recorder)
            limit = asyncio.Semaphore(concurrency)
            print(f"== {mode}", flush=True)
            rows = await asyncio.gather(*(
                run_case(agent, recorder, weather, case, definitions, topics_by_id, limit)
                for case in cases
            ))
            report["modes"][mode] = {"summary": summarize(list(rows)), "cases": list(rows)}
            print(mode, json.dumps(report["modes"][mode]["summary"], ensure_ascii=False))
    finally:
        retriever.close()
    return report


def main() -> None:
    """Parse options, run the evaluation and save the report"""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--concurrency", type=int, default=3)
    parser.add_argument(
        "--modes", nargs="+", choices=list(MODES), default=["thinking", "no_thinking"],
    )
    parser.add_argument("--only", nargs="+", metavar="CASE_ID", help="只跑这些用例")
    parser.add_argument(
        "--min-interval", type=float, default=0, metavar="SECONDS",
        help="两次模型调用开始时间的最小间隔，端点按分钟限流时使用",
    )
    options = parser.parse_args()
    report = asyncio.run(
        evaluate(options.concurrency, options.modes, options.only, options.min_interval),
    )
    REPORT_PATH.write_text(
        json.dumps(report, ensure_ascii=False, indent=2, default=str) + "\n", encoding="utf-8",
    )
    print(f"报告已写入 {REPORT_PATH.name}")


if __name__ == "__main__":
    main()
