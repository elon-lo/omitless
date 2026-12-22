"""Qdrant collection maintenance keyed by the corpus fingerprint

The collection stores payloads only: selection is by payload filters, and the long-tail
experiment (evaluation/retrieval-baseline.md) found no semantic channel worth serving
"""

from __future__ import annotations

import uuid
from typing import Any

from qdrant_client import QdrantClient
from qdrant_client.models import (
    FieldCondition,
    Filter,
    MatchValue,
    PayloadSchemaType,
    PointStruct,
)

from ..models import KnowledgeChunk
from .knowledge import GENERAL_CARRIER

COLLECTION_NAME = "travel_compliance"
# 检索条件用到的字段，服务模式下建索引；内存模式会忽略索引
PAYLOAD_INDEXES = {
    "review_status": PayloadSchemaType.KEYWORD,
    "transportation": PayloadSchemaType.KEYWORD,
    "carrier_code": PayloadSchemaType.KEYWORD,
    "topics": PayloadSchemaType.KEYWORD,
    "effective_from": PayloadSchemaType.DATETIME,
    "effective_to": PayloadSchemaType.DATETIME,
}


def chunk_payload(chunk: KnowledgeChunk, fingerprint: str = "") -> dict[str, Any]:
    """Serialize a knowledge chunk with the corpus fingerprint it was indexed under"""
    return {
        "chunk_id": chunk.source_id,
        "document_id": chunk.document_id,
        "title": chunk.title,
        "content": chunk.content,
        "authority": chunk.authority,
        "transportation": chunk.transportation,
        "carrier_code": chunk.carrier_code or GENERAL_CARRIER,
        "source_url": chunk.source_url,
        "document_version": chunk.document_version,
        "effective_from": chunk.effective_from,
        "effective_to": chunk.effective_to,
        "review_due": chunk.review_due,
        "reviewed_at": chunk.reviewed_at,
        "review_status": chunk.review_status,
        "section": chunk.section,
        "article": chunk.article,
        "page": chunk.page,
        "topics": chunk.topics,
        "position": chunk.position,
        "source_hash": chunk.source_hash,
        "corpus_fingerprint": fingerprint,
    }


def is_current(client: QdrantClient, collection: str, fingerprint: str) -> bool:
    """Whether the collection exists, is non-empty and every point carries the fingerprint"""
    if not client.collection_exists(collection):
        return False
    total = client.count(collection, exact=True).count
    matching = client.count(
        collection,
        count_filter=Filter(must=[
            FieldCondition(key="corpus_fingerprint", match=MatchValue(value=fingerprint)),
        ]),
        exact=True,
    ).count
    return total > 0 and matching == total


def rebuild(
    client: QdrantClient,
    collection: str,
    chunks: list[KnowledgeChunk],
    fingerprint: str,
) -> int:
    """Recreate the payload-only collection from chunks and return the indexed point count

    Raises:
        ValueError: If there are no chunks
        RuntimeError: If Qdrant reports a different point count than was written
    """
    if not chunks:
        raise ValueError("no approved knowledge chunks to publish")
    if client.collection_exists(collection):
        client.delete_collection(collection)
    client.create_collection(collection, vectors_config={})
    for field, schema in PAYLOAD_INDEXES.items():
        client.create_payload_index(collection, field, schema)
    client.upsert(collection, [
        PointStruct(
            id=str(uuid.uuid5(uuid.NAMESPACE_URL, chunk.source_id)),
            vector={},
            payload=chunk_payload(chunk, fingerprint),
        )
        for chunk in chunks
    ], wait=True)
    count = client.count(collection, exact=True).count
    if count != len(chunks):
        raise RuntimeError(f"Qdrant count mismatch: expected {len(chunks)}, got {count}")
    return count
