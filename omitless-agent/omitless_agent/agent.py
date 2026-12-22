"""Recommendation agent: the compiled workflow bound to one set of dependencies"""

from __future__ import annotations

from collections.abc import AsyncIterator

from .graph import (
    NODE_STAGES,
    AgentContext,
    Generator,
    Retriever,
    WeatherProvider,
    build_graph,
)
from .models import AgentRequest, AgentState, ProgressEvent, RecommendationOutput


class RecommendationAgent:
    """Runs the recommendation workflow with dependencies shared by every request"""

    def __init__(
        self,
        weather: WeatherProvider,
        retriever: Retriever,
        generator: Generator,
    ) -> None:
        """Bind the dependencies into the runtime context and compile the graph once"""
        self.context = AgentContext(weather, retriever, generator)
        self.workflow = build_graph()

    async def stream(
        self, request: AgentRequest,
    ) -> AsyncIterator[ProgressEvent | RecommendationOutput]:
        """Yield stage updates while the graph runs, then the validated plan

        Cancelling the consuming task cancels the nodes that are still running

        Raises:
            KnowledgeUnavailable: If required official rules are missing
            OutputTruncated: If the model reply hit max_tokens
            Exception: The last attempt's error when the repair fails as well
        """
        final: AgentState = {}
        reported: set[str] = set()
        async for mode, chunk in self.workflow.astream(
            {"request": request}, context=self.context, stream_mode=["tasks", "values"],
        ):
            if mode == "values":
                final = chunk
                continue
            # tasks 流在节点开始和结束时各发一次，只有开始事件带 triggers
            name = chunk["name"]
            if "triggers" in chunk and name in NODE_STAGES and name not in reported:
                reported.add(name)
                yield NODE_STAGES[name]
        yield final["output"]

    async def run(self, request: AgentRequest) -> RecommendationOutput:
        """Run the workflow to completion without stage updates"""
        state = await self.workflow.ainvoke({"request": request}, context=self.context)
        return state["output"]
