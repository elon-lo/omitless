"""Structured selection of official rule entries from Qdrant by payload filters"""

from __future__ import annotations

import asyncio
import logging
from datetime import timedelta
from pathlib import Path
from typing import Any

from qdrant_client import QdrantClient
from qdrant_client.models import (
    DatetimeRange,
    FieldCondition,
    Filter,
    IsNullCondition,
    MatchAny,
    MatchValue,
    PayloadField,
)

from ..models import AgentRequest, KnowledgeChunk
from ..settings import Settings, load_settings
from .index import COLLECTION_NAME, is_current, rebuild
from .knowledge import (
    GENERAL_CARRIER,
    KNOWLEDGE_DIR,
    SUPPORTED_CARRIERS,
    chunk_documents,
    corpus_fingerprint,
    date_notices,
    load_documents,
    today_cn,
    validate_documents,
)
from .topics import request_topics

logger = logging.getLogger(__name__)

# 单次选择的条目上限；单次适用的条目约 20–35 条，达到上限说明主题过宽或语料膨胀，需要复查
MAX_SELECTED_CHUNKS = 64


def carrier_scope(request: AgentRequest) -> list[str]:
    """Include general rules and the selected supported carrier"""
    scope = [GENERAL_CARRIER]
    if request.transportation == "AIR" and request.airline in SUPPORTED_CARRIERS:
        scope.append(request.airline)
    return scope


def request_filter(request: AgentRequest) -> Filter:
    """Build the Qdrant filter for approved rules in force during the trip that this request needs

    A rule applies when its validity overlaps the trip: it takes effect no later than the
    last trip day and lapses, if ever, no earlier than the first. A rule announced ahead of
    the trip is selected, one that lapses before departure is not, and a trip across a change
    gets both versions. Scope is transportation, carrier and the request's rule topics; an
    entry matches when it shares at least one topic with the request
    """
    first = request.start_date
    last = first + timedelta(days=request.travel_days - 1)
    must: list[Any] = [
        FieldCondition(key="review_status", match=MatchValue(value="approved")),
        FieldCondition(key="effective_from", range=DatetimeRange(lte=last.isoformat())),
        Filter(should=[
            IsNullCondition(is_null=PayloadField(key="effective_to")),
            FieldCondition(key="effective_to", range=DatetimeRange(gte=first.isoformat())),
        ]),
        FieldCondition(key="transportation", match=MatchValue(value=request.transportation)),
        FieldCondition(key="topics", match=MatchAny(any=request_topics(request))),
    ]
    if request.transportation == "AIR":
        must.append(FieldCondition(key="carrier_code", match=MatchAny(any=carrier_scope(request))))
    return Filter(must=must)


class QdrantRetriever:
    """Selects official rule entries from the Qdrant collection the Agent maintains"""

    def __init__(
        self,
        client: QdrantClient | None = None,
        collection: str = COLLECTION_NAME,
        knowledge_dir: Path = KNOWLEDGE_DIR,
        settings: Settings | None = None,
    ) -> None:
        """Initialize the retriever

        Args:
            client: Optional Qdrant client; defaults to the QDRANT_URL server
            collection: Collection name
            knowledge_dir: Directory of reviewed knowledge cards
            settings: Optional settings override. Defaults to loading from environment
        """
        if client is None:
            settings = settings or load_settings()
            client = QdrantClient(url=settings.qdrant_url)
        self.client = client
        self.collection = collection
        self.knowledge_dir = knowledge_dir

    async def ensure_ready(self) -> None:
        """Validate the cards and rebuild the collection when the corpus fingerprint changed

        Runs at Agent startup before serving requests, so the rebuild never races a query

        Raises:
            ValueError: If a knowledge card has authoring errors
            Exception: If Qdrant is unreachable; the Agent then refuses to start
        """
        today = today_cn()
        documents = load_documents(self.knowledge_dir)
        validate_documents(documents, today)
        overdue, inactive = date_notices(documents, today)
        if overdue:
            logger.warning(
                "知识卡复核逾期 count=%d documentIds=%s", len(overdue), ",".join(overdue),
            )
        if inactive:
            # 未生效或已失效的知识卡照常入库，由检索条件按日期排除
            logger.info(
                "知识卡不在有效期内 count=%d documentIds=%s", len(inactive), ",".join(inactive),
            )
        fingerprint = corpus_fingerprint(documents)
        if await asyncio.to_thread(is_current, self.client, self.collection, fingerprint):
            logger.info(
                "知识库已是最新 collection=%s fingerprint=%s", self.collection, fingerprint[:12],
            )
            return
        count = await asyncio.to_thread(
            rebuild, self.client, self.collection, chunk_documents(documents), fingerprint,
        )
        logger.info(
            "知识库已重建 collection=%s chunkCount=%d fingerprint=%s",
            self.collection, count, fingerprint[:12],
        )

    async def retrieve(self, request: AgentRequest) -> list[KnowledgeChunk]:
        """Select entries in scope and in force during the trip, in corpus order; none for CAR"""
        if request.transportation == "CAR":
            return []
        points, _ = await asyncio.to_thread(
            self.client.scroll,
            collection_name=self.collection,
            scroll_filter=request_filter(request),
            limit=MAX_SELECTED_CHUNKS,
            with_payload=True,
            with_vectors=False,
        )
        if len(points) >= MAX_SELECTED_CHUNKS:
            logger.warning("规则选择达到上限 limit=%d", MAX_SELECTED_CHUNKS)
        chunks = [chunk_from_payload(point.payload) for point in points]
        return sorted(chunks, key=lambda chunk: chunk.position)

    def close(self) -> None:
        """Close the Qdrant client connection"""
        self.client.close()


def chunk_from_payload(payload: dict[str, Any]) -> KnowledgeChunk:
    """Restore a knowledge chunk from its Qdrant payload"""
    return KnowledgeChunk(
        source_id=payload["chunk_id"],
        title=payload["title"],
        content=payload["content"],
        source_url=payload["source_url"],
        authority=payload.get("authority", ""),
        transportation=payload.get("transportation", ""),
        carrier_code=payload.get("carrier_code") or None,
        section=payload.get("section"),
        article=payload.get("article"),
        page=payload.get("page"),
        document_version=payload.get("document_version"),
        effective_from=payload.get("effective_from"),
        effective_to=payload.get("effective_to"),
        review_due=payload.get("review_due"),
        reviewed_at=payload.get("reviewed_at"),
        review_status=payload.get("review_status", "approved"),
        source_hash=payload.get("source_hash"),
        topics=payload.get("topics", []),
        document_id=payload.get("document_id", ""),
        position=payload.get("position", 0),
    )
