"""Ablation of the compliance notices: no official rules, rules without checks, the full chain

Counts the compliance notices whose numbers cannot be found in the official text, on the
gold trips of generation-cases.json, in three setups:

- bare: the production call with every knowledge requirement taken out of the system prompt
  and no rules in the user prompt, so the model writes notices from what it knows; one repair
  after a reply that breaks the output schema, as in production, and nothing else
- grounded: the full chain's first parsed reply; the selected rules are in the prompt, but no
  check or repair has touched it yet
- verified: the plan the full chain returns, after the numeric check degraded or dropped the
  notices it could not match; a degraded notice keeps only a fixed pointer to its cited text
  and is not counted as a notice

Every notice of an air or rail trip is checked by the production unsupported_numbers against
all entries in scope for the trip (approved, in force, transportation and carrier, any rule
topic). Production checks only the entries a notice cites, so this pool is wider and favours
bare. Self-drive trips have no official entries; their notices are counted apart. Weather,
call spacing and retries are those of evaluate_generation.py. The report keeps every notice
with an unmatched number for review
"""

from __future__ import annotations

import argparse
import asyncio
import json
import statistics
import sys
import time
from collections import Counter
from datetime import timedelta
from pathlib import Path

EVALUATION_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(EVALUATION_DIR.parent))

from langchain_core.messages import BaseMessage, HumanMessage, SystemMessage  # noqa: E402
from qdrant_client import QdrantClient  # noqa: E402

from evaluate_generation import (  # noqa: E402
    CASES_PATH,
    FixedWeather,
    RecordingGenerator,
    as_request,
    missing_items,
)
from omitless_agent.agent import RecommendationAgent  # noqa: E402
from omitless_agent.graph import MAX_ATTEMPTS, resolve_source_id  # noqa: E402
from omitless_agent.guardrails import unsupported_numbers  # noqa: E402
from omitless_agent.llm import LlmGenerator  # noqa: E402
from omitless_agent.models import (  # noqa: E402
    AgentRequest,
    KnowledgeChunk,
    ModelNotice,
    NoticeBase,
    OutputTruncated,
    WeatherContext,
)
from omitless_agent.retrieval.knowledge import chunk_documents, load_documents, today_cn  # noqa: E402
from omitless_agent.retrieval.search import QdrantRetriever, carrier_scope  # noqa: E402
from omitless_agent.settings import load_settings  # noqa: E402

REPORT_PATH = EVALUATION_DIR / "ablation-report.json"
# 不给原文这组的系统提示词：生产提示词里以左边开头的行换成右边（None 为删掉），其余行原样保留；
# 生产提示词改了这些行时直接报错，提醒同步这里
BARE_PROMPT_LINES: dict[str, str | None] = {
    "- trip.tripPurpose 为出行目的": (
        "- trip.tripPurpose 为出行目的：TOURISM 旅游；BUSINESS 商务，考虑正装、办公电子设备"
        "及其配件，带笔记本电脑时单列电脑充电器；VISITING 探亲访友，考虑礼品与特产。"
    ),
    "- note 中用户明确要带的物品": (
        "- note 中用户明确要带的物品按原名单独列出，不得省略或换成其他物品；"
        "有运输限制的按运输规定放入对应分区，并在合规提醒中说明。"
    ),
    "## 4. 运输规则与法规引用": "## 4. 运输规则提醒",
    "- knowledge 中每个片段的 content": None,
    "- knowledge 片段的 effectiveFrom": None,
    "- complianceNotices 仅依据 knowledge 生成": (
        "- 本次没有提供官方规则原文，complianceNotices 依据你掌握的中国现行民航、铁路运输规定生成，"
        "结论不得超出规定的授权范围；普通出行常识严禁冒充法规。"
    ),
    "- 只就本次 items 中的物品": (
        "- 只就本次 items 中的物品、出行条件（交通方式、航司、同行人群、特殊需求、活动、住宿、"
        "行李方式）或 note 实际涉及的主题生成提醒，本次不涉及的主题不生成提醒，例如清单中没有刀具、"
        "工具时不生成锐器提醒。"
    ),
    "- 按主题组织提醒": (
        "- 按主题组织提醒，不逐条复述规定。同一主题最多生成一条 complianceNotice：民航局、"
        "铁路与航司等多个来源的要求合并表达，相同限制只说一次，互补要求都保留，不遗漏任一独立要求；"
        "不同来源、物品类型或适用条件的要求存在差异时写明各自适用范围，不自行裁定冲突。"
    ),
    "- 数值、单位与适用条件照抄原文": (
        "- 写明规定中的具体数值、单位与适用条件，不换算、不取整；规定附带“经航空公司批准”"
        "“经安全检查确认后”等条件的，提醒中保留该条件。"
    ),
    "- 每条 text 不超过500字": (
        "- 每条 text 不超过500字：只写关键的数字、单位和条件，用自己的话串联。"
    ),
    "- 每条 complianceNotice 必须附带 citations": (
        "- 本次没有可引用的官方片段，每条 complianceNotice 的 citations 为空数组 []。"
    ),
    "- 提醒 title 和 text 中的每个数字": (
        "- 不在提醒中复述 note 或出行信息里的件数、人数、天数（如“此次携带三块电池”），"
        "这些数量写进物品的 quantity 或 recommendationNote。"
    ),
    "- 严禁在 items[].recommendationNote": None,
    "- knowledge 的规则主题": "- 滑雪板、雪杖这类没有对应类别的物品使用 OTHER。",
    '"citations": ["引用片段的sourceId"]': '"citations": []',
}


def bare_system_prompt(production: str) -> str:
    """The production system prompt with the lines of BARE_PROMPT_LINES swapped

    Raises:
        ValueError: If a listed line is missing or repeated, or the result still mentions
            the knowledge input
    """
    lines: list[str] = []
    used: Counter[str] = Counter()
    for line in production.splitlines():
        stripped = line.lstrip()
        prefix = next((prefix for prefix in BARE_PROMPT_LINES if stripped.startswith(prefix)), None)
        if prefix is None:
            lines.append(line)
            continue
        used[prefix] += 1
        replacement = BARE_PROMPT_LINES[prefix]
        if replacement is not None:
            lines.append(line[: len(line) - len(stripped)] + replacement)
    stale = [prefix for prefix in BARE_PROMPT_LINES if used[prefix] != 1]
    prompt = "\n".join(lines)
    if stale or "knowledge" in prompt or "sourceId" in prompt:
        raise ValueError(f"生产系统提示词已改动，请同步 BARE_PROMPT_LINES：{stale}")
    return prompt


class BareGenerator(LlmGenerator):
    """The production call with the official rules taken out of both prompts"""

    def _messages(
        self,
        request: AgentRequest,
        weather: WeatherContext | None,
        chunks: list[KnowledgeChunk],
        repair: str | None,
    ) -> list[BaseMessage]:
        """Production messages without the knowledge requirements and the knowledge field"""
        system, user = super()._messages(request, weather, [], repair)
        prompt = json.loads(user.content)
        del prompt["knowledge"]
        return [
            SystemMessage(bare_system_prompt(system.content)),
            HumanMessage(json.dumps(prompt, ensure_ascii=False, indent=2)),
        ]


def entries_in_scope(request: AgentRequest, chunks: list[KnowledgeChunk]) -> list[KnowledgeChunk]:
    """Entries production may select for the trip whatever their rule topics; none for CAR"""
    first = request.start_date.isoformat()
    last = (request.start_date + timedelta(days=request.travel_days - 1)).isoformat()
    scope = carrier_scope(request)
    return [
        chunk for chunk in chunks
        if chunk.review_status == "approved"
        and chunk.transportation == request.transportation
        and (chunk.carrier_code or "") in scope
        and (chunk.effective_from or "") <= last
        and (chunk.effective_to is None or chunk.effective_to >= first)
    ]


def unmatched(notices: list[NoticeBase], pool: list[KnowledgeChunk]) -> list[dict]:
    """Notices holding a number that no entry in the pool contains, with those numbers"""
    flagged = []
    for notice in notices:
        numbers = unsupported_numbers(f"{notice.title}\n{notice.text}", pool)
        if numbers:
            flagged.append({"title": notice.title, "text": notice.text, "numbers": numbers})
    return flagged


def cited_check(notices: list[ModelNotice], selected: dict[str, KnowledgeChunk]) -> dict:
    """How the production check would treat the model's notices, ids resolved as assemble does

    A notice fails when it cites no selected entry or holds a number its cited entries lack
    """
    failing = miscopied = unknown = 0
    for notice in notices:
        targets = [resolve_source_id(source_id, selected) for source_id in notice.citations]
        miscopied += sum(
            target is not None and target != source_id
            for source_id, target in zip(notice.citations, targets, strict=True)
        )
        unknown += targets.count(None)
        cited = [selected[target] for target in dict.fromkeys(targets) if target is not None]
        failing += not cited or bool(
            unsupported_numbers(f"{notice.title}\n{notice.text}", cited)
        )
    return {"failing": failing, "miscopied_ids": miscopied, "unknown_ids": unknown}


def covered_topics(
    notices: list[ModelNotice], selected: dict[str, KnowledgeChunk],
) -> list[str]:
    """Rule topics of the selected entries the notices cite"""
    return sorted({
        topic
        for notice in notices
        for source_id in notice.citations
        if (target := resolve_source_id(source_id, selected)) is not None
        for topic in selected[target].topics
    })


async def run_bare(
    recorder: RecordingGenerator,
    weather: FixedWeather,
    case: dict,
    definitions: dict,
    chunks: list[KnowledgeChunk],
) -> dict:
    """Ask the model without rules, repairing a broken reply once as production does"""
    request = as_request(case)
    request_id = str(request.request_id)
    weather.overrides[request_id] = case.get("weather", {})
    context = await weather.fetch(request)
    started = time.perf_counter()
    output, error, repair = None, None, None
    for _ in range(MAX_ATTEMPTS):
        try:
            output = (await recorder.generate(request, context, [], repair)).output
            error = None
            break
        except Exception as failure:  # noqa: BLE001 评测要记录每种失败而不是中断整轮
            error = f"{type(failure).__name__}: {failure}"
            if isinstance(failure, OutputTruncated):
                break
            repair = str(failure) or type(failure).__name__
    calls = recorder.calls.get(request_id, [])
    row = trip_row(case, request, calls, started, recorder, error)
    if output is not None:
        pool = entries_in_scope(request, chunks)
        row["bare"] = {
            "notices": len(output.compliance_notices),
            "unmatched": unmatched(output.compliance_notices, pool),
            "missing_items": missing_items(output.items, case["expected_items"], definitions),
        }
    print_row(row, "bare")
    return row


async def run_full(
    agent: RecommendationAgent,
    recorder: RecordingGenerator,
    weather: FixedWeather,
    retriever: QdrantRetriever,
    case: dict,
    definitions: dict,
    chunks: list[KnowledgeChunk],
) -> dict:
    """Run the full chain; its first parsed reply is grounded and its plan is verified"""
    request = as_request(case)
    request_id = str(request.request_id)
    weather.overrides[request_id] = case.get("weather", {})
    # 选择是确定性的，与图里那次结果相同
    selected = {chunk.source_id: chunk for chunk in await retriever.retrieve(request)}
    pool = entries_in_scope(request, chunks)
    started = time.perf_counter()
    try:
        plan = await agent.run(request)
        error = None
    except Exception as failure:  # noqa: BLE001 评测要记录每种失败而不是中断整轮
        plan, error = None, f"{type(failure).__name__}: {failure}"
    calls = recorder.calls.get(request_id, [])
    row = trip_row(case, request, calls, started, recorder, error)
    # 只有成功解析的调用才记了 output；修复之前的第一份就是没经过任何核对的回答
    first = next((call["output"] for call in calls if "output" in call), None)
    if first is not None:
        topics = covered_topics(first.compliance_notices, selected)
        row["grounded"] = {
            "notices": len(first.compliance_notices),
            "unmatched": unmatched(first.compliance_notices, pool),
            "cited_check": cited_check(first.compliance_notices, selected),
            "missing_topics": [topic for topic in case["expected_topics"] if topic not in topics],
            "missing_items": missing_items(first.items, case["expected_items"], definitions),
        }
    if plan is not None:
        # 降级的提醒只剩固定文案，不算作提醒，口径与降级前删除的做法一致
        notices = [notice for notice in plan.compliance_notices if notice.verified]
        # 提醒的引用都由图从本次选中的条目生成
        topics = {
            topic
            for notice in notices
            for citation in notice.citations
            for topic in selected[citation.source_id].topics
        }
        row["verified"] = {
            "notices": len(notices),
            "unmatched": unmatched(notices, pool),
            "dropped": plan.generation_meta.get("droppedNotices", []),
            "missing_topics": [topic for topic in case["expected_topics"] if topic not in topics],
            "missing_items": missing_items(plan.items, case["expected_items"], definitions),
        }
    print_row(row, "grounded", "verified")
    return row


def trip_row(
    case: dict,
    request: AgentRequest,
    calls: list[dict],
    started: float,
    recorder: RecordingGenerator,
    error: str | None,
) -> dict:
    """Fields every trip reports whatever the setup: calls, retries, the adopted call's usage"""
    waited_ms = int(recorder.waited.get(str(request.request_id), 0) * 1000)
    adopted = calls[-1] if calls and "output" in calls[-1] else {}
    return {
        "id": case["id"],
        "transportation": request.transportation,
        "expected_topics": case["expected_topics"],
        "expected_items": case["expected_items"],
        "error": error,
        "calls": len(calls),
        "rate_limit_retries": sum(call["rate_limit_retries"] for call in calls),
        "connection_retries": sum(call["connection_retries"] for call in calls),
        "input_tokens": adopted.get("inputTokens"),
        "output_tokens": adopted.get("outputTokens"),
        "wall_ms": int((time.perf_counter() - started) * 1000) - waited_ms,
    }


def print_row(row: dict, *groups: str) -> None:
    """One progress line per trip"""
    parts = [
        f"{group}={row[group]['notices']}/{len(row[group]['unmatched'])}"
        for group in groups if group in row
    ]
    print(
        f"{row['id']}: calls={row['calls']} wall={row['wall_ms']}ms "
        f"notices/unmatched {' '.join(parts)} error={row['error']}",
        flush=True,
    )


def summarize(rows: list[dict], group: str) -> dict:
    """Notices with unmatched numbers and the other counts of one setup over one run"""
    scored = [row for row in rows if group in row]
    ruled = [row for row in scored if row["transportation"] != "CAR"]
    notices = sum(row[group]["notices"] for row in ruled)
    flagged = sum(len(row[group]["unmatched"]) for row in ruled)
    expected_items = sum(len(row["expected_items"]) for row in scored)
    summary = {
        "trips": len(rows),
        "succeeded": len(scored),
        "ruled_trips": len(ruled),
        "notices": notices,
        "unmatched_notices": flagged,
        "unmatched_share": flagged / notices if notices else None,
        "trips_with_unmatched": sum(bool(row[group]["unmatched"]) for row in ruled),
        "car_notices": sum(
            row[group]["notices"] for row in scored if row["transportation"] == "CAR"
        ),
        "item_recall": (
            (expected_items - sum(len(row[group]["missing_items"]) for row in scored))
            / expected_items if expected_items else None
        ),
    }
    if group != "bare":
        expected_topics = sum(len(row["expected_topics"]) for row in scored)
        missing = sum(len(row[group]["missing_topics"]) for row in scored)
        summary["topic_coverage"] = (
            (expected_topics - missing) / expected_topics if expected_topics else None
        )
    if group == "grounded":
        for name in ("failing", "miscopied_ids", "unknown_ids"):
            summary[f"cited_check_{name}"] = sum(row[group]["cited_check"][name] for row in ruled)
    if group == "verified":
        summary["dropped_notices"] = sum(len(row[group]["dropped"]) for row in ruled)
    return summary


def usage(rows: list[dict]) -> dict:
    """Median tokens of the adopted call and median trip time, waits left out"""

    def median(values: list) -> float | None:
        values = [value for value in values if value is not None]
        return statistics.median(values) if values else None

    return {
        "median_input_tokens": median([row["input_tokens"] for row in rows]),
        "median_output_tokens": median([row["output_tokens"] for row in rows]),
        "median_wall_ms": median([row["wall_ms"] for row in rows]),
        "repaired": sum(row["calls"] > 1 for row in rows),
        "rate_limit_retries": sum(row["rate_limit_retries"] for row in rows),
        "connection_retries": sum(row["connection_retries"] for row in rows),
    }


async def evaluate(
    bare_runs: int, full_runs: int, only: list[str] | None, min_interval: float,
) -> dict:
    """Run the bare setup and the full chain the given number of times each"""
    gold = json.loads(CASES_PATH.read_text(encoding="utf-8"))
    cases, definitions = gold["cases"], gold["items"]
    if only:
        cases = [case for case in cases if case["id"] in only]
    chunks = chunk_documents(load_documents())
    retriever = QdrantRetriever(client=QdrantClient(":memory:"))
    await retriever.ensure_ready()
    # 沿用 .env 的厂商参数，默认即关闭 DeepSeek 思考；基线结论在关闭思考下得出
    settings = load_settings()
    report: dict = {
        "date": today_cn().isoformat(), "case_count": len(cases), "model": settings.llm_model,
        "bare": [], "full": [],
    }
    try:
        for run in range(1, bare_runs + 1):
            print(f"== bare {run}", flush=True)
            recorder = RecordingGenerator(BareGenerator(settings=settings), min_interval)
            weather = FixedWeather()
            rows = [
                await run_bare(recorder, weather, case, definitions, chunks) for case in cases
            ]
            summary = {"bare": summarize(rows, "bare"), "usage": usage(rows)}
            report["bare"].append({"summary": summary, "cases": rows})
            print(json.dumps(summary, ensure_ascii=False), flush=True)
        for run in range(1, full_runs + 1):
            print(f"== full {run}", flush=True)
            recorder = RecordingGenerator(LlmGenerator(settings=settings), min_interval)
            weather = FixedWeather()
            agent = RecommendationAgent(weather, retriever, recorder)
            rows = [
                await run_full(agent, recorder, weather, retriever, case, definitions, chunks)
                for case in cases
            ]
            summary = {
                "grounded": summarize(rows, "grounded"),
                "verified": summarize(rows, "verified"),
                "usage": usage(rows),
            }
            report["full"].append({"summary": summary, "cases": rows})
            print(json.dumps(summary, ensure_ascii=False), flush=True)
    finally:
        retriever.close()
    return report


def main() -> None:
    """Parse options, run the ablation and save the report"""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--bare-runs", type=int, default=3, help="不给原文这组跑几遍")
    parser.add_argument("--full-runs", type=int, default=1, help="完整链路跑几遍")
    parser.add_argument("--only", nargs="+", metavar="CASE_ID", help="只跑这些用例")
    parser.add_argument(
        "--min-interval", type=float, default=0, metavar="SECONDS",
        help="两次模型调用开始时间的最小间隔，端点按分钟限流时使用",
    )
    options = parser.parse_args()
    report = asyncio.run(
        evaluate(options.bare_runs, options.full_runs, options.only, options.min_interval),
    )
    REPORT_PATH.write_text(
        json.dumps(report, ensure_ascii=False, indent=2, default=str) + "\n", encoding="utf-8",
    )
    print(f"报告已写入 {REPORT_PATH.name}")


if __name__ == "__main__":
    main()
