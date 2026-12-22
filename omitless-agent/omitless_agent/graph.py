"""LangGraph workflow built from module-level nodes; dependencies come from the runtime context"""

from __future__ import annotations

import logging
from dataclasses import dataclass
from difflib import SequenceMatcher
from typing import Literal, Protocol

from langgraph.graph import END, START, StateGraph
from langgraph.graph.state import CompiledStateGraph
from langgraph.runtime import Runtime

from .guardrails import (
    NOTICE_UNVERIFIED,
    apply_hard_rules,
    attach_rule_citations,
    remove_unsupported_note_sentences,
    review_output,
    settle_notices,
)
from .logging_utils import join_values, log_stage
from .models import (
    AgentRequest,
    AgentState,
    Citation,
    ComplianceNotice,
    Generation,
    GuardrailFailure,
    KnowledgeChunk,
    KnowledgeUnavailable,
    OutputTruncated,
    ProgressEvent,
    RecommendationItem,
    RecommendationOutput,
    WeatherContext,
)

logger = logging.getLogger(__name__)

# 首次生成加一次修复；同样的输入再修复一次很少能改对，只会让用户多等一次模型调用
MAX_ATTEMPTS = 2
# 模型偶尔抄错 sourceId，评测中把 cn-air-ca-conditions-… 写成 cn-air-ca-ca-conditions-…，
# 相似度 0.958；门槛定高，是因为差得多的错编号最接近的往往是别的条目，
# 3C 条目抄错后最接近的是电池注意事项，相似度 0.824
SOURCE_ID_MATCH_RATIO = 0.9


class WeatherProvider(Protocol):
    """Destination weather source with a process-lifetime HTTP client"""

    async def start(self) -> None:
        """Open resources shared by every request"""
        ...

    async def fetch(self, request: AgentRequest) -> WeatherContext:
        """Fetch weather context for request"""
        ...

    async def aclose(self) -> None:
        """Release resources opened by start"""
        ...


class Retriever(Protocol):
    """Official rule retrieval backed by a collection the Agent maintains"""

    async def ensure_ready(self) -> None:
        """Validate the knowledge cards and sync the collection before serving requests"""
        ...

    async def retrieve(self, request: AgentRequest) -> list[KnowledgeChunk]:
        """Select every rule entry in force that matches the request's scope and topics"""
        ...

    def close(self) -> None:
        """Close the rule store connection"""
        ...


class Generator(Protocol):
    """Structured packing recommendation generation via LLM"""

    async def generate(
        self,
        request: AgentRequest,
        weather: WeatherContext | None,
        chunks: list[KnowledgeChunk],
        repair: str | None = None,
    ) -> Generation:
        """Generate the model's fields with usage; the graph adds context fields"""
        ...


@dataclass(frozen=True)
class AgentContext:
    """Dependencies shared by every run, injected into nodes through the LangGraph runtime"""

    weather: WeatherProvider
    retriever: Retriever
    generator: Generator


# 节点开始执行时推送对应阶段，由调用方从 tasks 流里读出；不用 custom 流，是因为 LangGraph 的
# stream writer 在 Python 3.11 以下的异步节点里取不到运行上下文；
# 修复时 generate 再次开始，不重复推送
NODE_STAGES: dict[str, ProgressEvent] = {
    "accept": ProgressEvent(stage="STARTED", message="已受理生成请求"),
    "weather_context": ProgressEvent(stage="WEATHER", message="正在查询目的地天气"),
    "collect_context": ProgressEvent(stage="KNOWLEDGE", message="正在整理运输规则"),
    "generate": ProgressEvent(stage="GENERATING", message="正在生成行李清单"),
}


async def accept(state: AgentState) -> AgentState:
    """Entry node fanning out to both context branches; its start is reported as STARTED"""
    return {}


async def weather_context(state: AgentState, runtime: Runtime[AgentContext]) -> AgentState:
    """Fetch weather once; the client owns endpoint retries and per-endpoint degradation"""
    request = state["request"]
    try:
        with log_stage(logger, "天气查询") as summary:
            weather = await runtime.context.weather.fetch(request)
            summary.update(
                daily=weather.daily.status, dayCount=len(weather.daily.data),
                alerts=weather.alerts.status, alertCount=len(weather.alerts.data),
            )
    except Exception as error:
        logger.warning("天气查询失败 action=WEATHER_UNAVAILABLE error=%r", error)
        weather = WeatherContext()
    # 逐日预报和预警都失败才算天气不可用，只缺一项时模型仍能用另一项
    codes = [] if weather.available else ["WEATHER_UNAVAILABLE"]
    return {"weather": weather, "degradation_codes": codes}


async def retrieve_context(state: AgentState, runtime: Runtime[AgentContext]) -> AgentState:
    """Select the official rule entries in scope; every selected entry reaches the prompt

    Raises:
        KnowledgeUnavailable: If retrieval fails for AIR or TRAIN
    """
    request = state["request"]
    if request.transportation == "CAR":
        logger.info("跳过规则检索 reason=CAR")
        return {"chunks": []}
    try:
        with log_stage(logger, "规则检索") as summary:
            chunks = await runtime.context.retriever.retrieve(request)
            summary["chunkCount"] = len(chunks)
    except Exception as error:
        logger.warning("知识检索不可用 code=KNOWLEDGE_UNAVAILABLE error=%r", error)
        raise KnowledgeUnavailable("没有有效的官方运输规则片段") from error
    # 复核逾期是维护者的待办，启动时已记日志、每周 CI 也会检查，用户无从处理，不写入降级码
    return {"chunks": chunks}


async def collect_context(state: AgentState) -> AgentState:
    """Join both context branches; AIR and TRAIN cannot generate without official rules

    Raises:
        KnowledgeUnavailable: If no rule chunk is in force for AIR or TRAIN
    """
    request = state["request"]
    if request.transportation in {"AIR", "TRAIN"} and not state.get("chunks"):
        logger.warning("知识不可用 code=KNOWLEDGE_UNAVAILABLE reason=EMPTY_RETRIEVAL")
        raise KnowledgeUnavailable("没有有效的官方运输规则片段")
    return {}


def resolve_source_id(source_id: str, entries: dict[str, KnowledgeChunk]) -> str | None:
    """The selected entry an id names, allowing a miscopy close to exactly one selected entry

    The citation is then built from that entry and numbers are checked against its text, so
    a corrected id never lets through a number the entry lacks
    """
    if source_id in entries:
        return source_id
    close = [
        candidate for candidate in entries
        if SequenceMatcher(None, source_id, candidate).ratio() >= SOURCE_ID_MATCH_RATIO
    ]
    return close[0] if len(close) == 1 else None


def assemble(generation: Generation, state: AgentState, repair_count: int) -> RecommendationOutput:
    """Wrap the model's fields with context-derived ones

    The LLM names the entries it cites by sourceId; each citation is built from its entry,
    so titles, links and locators always match the selected rules. A miscopied id close to
    exactly one selected entry is corrected to it; any other id naming no selected entry is
    dropped. weather and sources come from the workflow context; generationMeta describes
    the call whose output was accepted
    """
    output = generation.output
    entries = {chunk.source_id: chunk for chunk in state.get("chunks", [])}
    unknown: list[str] = []
    corrected: dict[str, str] = {}

    def cite(source_ids: list[str]) -> list[Citation]:
        resolved = []
        for source_id in source_ids:
            target = resolve_source_id(source_id, entries)
            if target is None:
                unknown.append(source_id)
                continue
            if target != source_id:
                corrected[source_id] = target
            resolved.append(target)
        return [entries[source_id].citation() for source_id in dict.fromkeys(resolved)]

    items = [
        RecommendationItem(**item.model_dump(exclude={"citations"}), citations=cite(item.citations))
        for item in output.items
    ]
    notices = [
        ComplianceNotice(title=notice.title, text=notice.text, citations=cite(notice.citations))
        for notice in output.compliance_notices
    ]
    if unknown:
        logger.warning(
            "模型引用了本次未选中的条目，已忽略 sourceIds=%s", join_values(dict.fromkeys(unknown)),
        )
    for written, target in corrected.items():
        logger.warning(
            "条目编号有误，已纠正为最接近的选中条目 sourceId=%s correctedTo=%s", written, target,
        )
    return RecommendationOutput(
        items=items,
        complianceNotices=notices,
        packingTips=output.packing_tips,
        weather=state.get("weather"),
        sources=[chunk.source() for chunk in state.get("chunks", [])],
        generationMeta={
            "model": generation.model,
            "inputTokens": generation.input_tokens,
            "outputTokens": generation.output_tokens,
            "durationMs": generation.duration_ms,
            "repairCount": repair_count,
            # 空列表也写入，区分"核对过、没有纠正"和此前生成的旧计划
            "correctedSourceIds": [
                {"sourceId": written, "correctedTo": target}
                for written, target in corrected.items()
            ],
        },
    )


async def generate(state: AgentState, runtime: Runtime[AgentContext]) -> AgentState:
    """Call the model; a later attempt sends the previous failure as the repair hint

    Raises:
        OutputTruncated: If the reply hit max_tokens; a repair under the same limit is cut too
        Exception: The last attempt's own error, so callers see what actually failed
    """
    request = state["request"]
    attempt = state.get("attempts", 0) + 1
    try:
        with log_stage(logger, "清单生成" if attempt == 1 else "清单修复") as summary:
            generation = await runtime.context.generator.generate(
                request, state["weather"], state["chunks"], repair=state.get("last_error"),
            )
            summary["itemCount"] = len(generation.output.items)
    except OutputTruncated:
        raise
    except Exception as error:
        if attempt >= MAX_ATTEMPTS:
            raise
        logger.warning("清单生成失败，准备修复 attempt=%d error=%r", attempt, error)
        # 超时等异常没有消息，空字符串会被路由当成成功，所以退回异常类型名
        reason = str(error) or type(error).__name__
        return {"attempts": attempt, "output": None, "last_error": reason}
    return {
        "attempts": attempt,
        "output": assemble(generation, state, attempt - 1),
        "last_error": None,
    }


async def guardrail(state: AgentState) -> AgentState:
    """Settle failing notices and route every other problem back to generation like a model error

    A notice problem never fails the plan: a notice whose numbers its cited text lacks keeps
    its citations with a fixed pointer to that text in place of the summary, one citing no
    selected entry is dropped, and NOTICE_UNVERIFIED is recorded. Notice problems still ride
    along in a repair that other problems trigger, so the new attempt can keep those notices

    Raises:
        GuardrailFailure: If the last attempt still has problems besides its notices
    """
    output = state.get("output")
    # 生成本身失败时没有输出可校验，last_error 已由生成节点写入，直接交给路由进入修复
    if output is None:
        return {}
    request = state["request"]
    attempt = state["attempts"]
    with log_stage(logger, "输出校验", repairCount=attempt - 1) as summary:
        review = review_output(request, output, state["chunks"])
        summary["problemCount"] = len(review.output_problems) + len(review.notice_problems)
    if review.output_problems:
        hint = review.repair_hint()
        if attempt >= MAX_ATTEMPTS:
            raise GuardrailFailure(hint)
        logger.warning("输出校验失败，准备修复 attempt=%d reason=%s", attempt, hint)
        return {"last_error": hint}
    settled = settle_notices(output, review, state["chunks"])
    for record in settled:
        logger.warning(
            "合规提醒未通过校验，已%s title=%s reason=%s",
            "改为展示所引原文" if record["action"] == "DEGRADED" else "删除",
            record["title"], record["reason"],
        )
    # 空列表也写入，区分"校验过、没有降级或删除"和此前生成的旧计划
    output.generation_meta["droppedNotices"] = settled
    codes = set(state.get("degradation_codes", []))
    # 自驾本就不该有合规提醒，删掉不算降级
    if settled and request.transportation != "CAR":
        codes.add(NOTICE_UNVERIFIED)
    output.degradation_codes = sorted(codes)
    return {"output": output}


def route_after_guardrail(state: AgentState) -> Literal["generate", "hard_rules"]:
    """Generation errors and guardrail failures share this route back to generation"""
    return "generate" if state.get("last_error") else "hard_rules"


async def hard_rules(state: AgentState) -> AgentState:
    """Apply the hard rules, cite item rules, then drop note sentences the citations lack"""
    request = state["request"]
    output = state["output"]
    assert output is not None
    chunks = state.get("chunks", [])
    output.items, adjustments = apply_hard_rules(request, output.items, chunks)
    output.items = attach_rule_citations(output.items, chunks)
    output.items, removed = remove_unsupported_note_sentences(output.items, chunks)
    # 空列表也写入，区分"执行过、没有调整"和执行前生成的旧计划
    output.generation_meta["ruleAdjustments"] = adjustments
    output.generation_meta["removedNoteSentences"] = removed
    for adjustment in adjustments:
        logger.info(
            "硬规则调整清单 ruleId=%s action=%s itemName=%s",
            adjustment["ruleId"], adjustment["action"], adjustment["itemName"],
        )
    # 只记物品名和数字，不记说明原文
    for record in removed:
        logger.warning(
            "物品说明含所引原文没有的数字，已删除该句 itemName=%s numbers=%s",
            record["itemName"], record["numbers"],
        )
    return {"output": output}


def build_graph() -> CompiledStateGraph:
    """Compile the workflow; weather and rule retrieval run in parallel"""
    graph = StateGraph(AgentState, context_schema=AgentContext)
    graph.add_node("accept", accept)
    graph.add_node("weather_context", weather_context)
    graph.add_node("retrieve_context", retrieve_context)
    graph.add_node("collect_context", collect_context)
    graph.add_node("generate", generate)
    graph.add_node("guardrail", guardrail)
    graph.add_node("hard_rules", hard_rules)
    graph.add_edge(START, "accept")
    graph.add_edge("accept", "weather_context")
    graph.add_edge("accept", "retrieve_context")
    graph.add_edge(["weather_context", "retrieve_context"], "collect_context")
    graph.add_edge("collect_context", "generate")
    graph.add_edge("generate", "guardrail")
    graph.add_conditional_edges("guardrail", route_after_guardrail)
    graph.add_edge("hard_rules", END)
    return graph.compile()
