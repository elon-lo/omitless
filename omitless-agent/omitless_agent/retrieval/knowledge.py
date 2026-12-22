"""Reviewed knowledge cards: loading, validation, entry expansion and corpus fingerprint"""

from __future__ import annotations

import hashlib
import json
import re
from dataclasses import dataclass
from datetime import date, datetime
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from ..models import BUSINESS_TIMEZONE, KnowledgeChunk
from .topics import TOPICS

KNOWLEDGE_DIR = Path(__file__).resolve().parents[2] / "knowledge"
GENERAL_CARRIER = ""
SUPPORTED_CARRIERS = frozenset({"CA", "MU", "CZ", "HU", "9C", "3U", "ZH", "MF", "SC"})
REQUIRED_FIELDS = {
    "id", "title", "kind", "authority", "transportation", "carrier_code", "source_url",
    "archive_url", "document_version", "effective_from", "effective_to", "review_due",
    "reviewed_at", "review_status", "source_hash", "entries",
}
REQUIRED_ENTRY_FIELDS = {"id", "section", "article", "page", "topics", "text"}
MANUAL_SOURCE_CHECK = "manual"
# 集合结构的版本，计入语料指纹；集合字段或存储方式改变时修改，已有集合在下次启动时重建
COLLECTION_LAYOUT = "payload-only-v1"
ALLOWED_TRANSPORT = {"AIR", "TRAIN"}
ALLOWED_SOURCE_DOMAINS = (
    "caac.gov.cn",
    "nra.gov.cn",
    "gov.cn",
    "airchina.com.cn",
    "ceair.com",
    "csair.com",
    "hnair.com",
    "ch.com",
    "sichuanair.com",
    "shenzhenair.com",
    "xiamenair.com",
    # 厦航官网的行李与危险品规定页托管在 rescms.xiamenair.cn
    "xiamenair.cn",
    "sda.cn",
)
_ID_PATTERN = re.compile(r"[a-z0-9][a-z0-9._-]*")
_HASH_PATTERN = re.compile(r"[0-9a-f]{64}")


@dataclass
class KnowledgeDocument:
    """One official document: card metadata with its verbatim entries"""

    path: Path
    metadata: dict[str, Any]


def today_cn() -> date:
    """Return the current date in Shanghai time"""
    return datetime.now(BUSINESS_TIMEZONE).date()


def load_documents(root: Path = KNOWLEDGE_DIR) -> list[KnowledgeDocument]:
    """Load JSON knowledge cards from root"""
    result = []
    for path in sorted(root.glob("*.json")):
        try:
            metadata = json.loads(path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as error:
            raise ValueError(f"{path.name}: invalid JSON") from error
        if not isinstance(metadata, dict):
            raise ValueError(f"{path.name}: card must be a JSON object")
        result.append(KnowledgeDocument(path=path, metadata=metadata))
    return result


def chunk_documents(documents: list[KnowledgeDocument]) -> list[KnowledgeChunk]:
    """Expand every card entry into one knowledge chunk carrying the card metadata"""
    chunks = []
    for document in documents:
        metadata = document.metadata
        for entry in metadata["entries"]:
            chunks.append(
                KnowledgeChunk(
                    source_id=f"{metadata['id']}-{entry['id']}",
                    title=metadata["title"],
                    content=entry["text"],
                    source_url=metadata["source_url"],
                    authority=metadata["authority"],
                    transportation=metadata["transportation"],
                    carrier_code=metadata["carrier_code"],
                    section=entry["section"],
                    article=entry["article"],
                    page=entry["page"],
                    document_version=metadata["document_version"],
                    effective_from=metadata["effective_from"],
                    effective_to=metadata["effective_to"],
                    review_due=metadata["review_due"],
                    reviewed_at=metadata["reviewed_at"],
                    review_status=metadata["review_status"],
                    source_hash=metadata["source_hash"],
                    topics=list(entry["topics"]),
                    document_id=metadata["id"],
                    position=len(chunks),
                )
            )
    return chunks


def is_review_overdue(chunk: KnowledgeChunk, today: date) -> bool:
    """Report overdue manual review independently of rule validity"""
    return bool(chunk.review_due) and date.fromisoformat(chunk.review_due) < today


def source_fingerprint(metadata: dict[str, Any]) -> str:
    """Fingerprint the reviewed source URL, version and every entry text in order"""
    canonical = "\n".join([
        metadata["source_url"],
        metadata["document_version"],
        *(entry["text"] for entry in metadata["entries"]),
    ])
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def corpus_fingerprint(documents: list[KnowledgeDocument]) -> str:
    """Fingerprint every card file and the collection layout

    Any edit to a card, including review dates, or a layout change yields a new value,
    which tells startup to rebuild the collection
    """
    digest = hashlib.sha256(COLLECTION_LAYOUT.encode("utf-8"))
    for document in documents:
        digest.update(b"\0" + document.path.name.encode("utf-8") + b"\0")
        digest.update(document.path.read_bytes())
    return digest.hexdigest()


def _parse_date(name: str, field: str, value: object, nullable: bool = False) -> date | None:
    """Parse a YYYY-MM-DD card value with a maintainer-friendly error"""
    if value is None and nullable:
        return None
    if not isinstance(value, str):
        raise ValueError(f"{name}: {field} 必须是 YYYY-MM-DD 字符串")
    try:
        return date.fromisoformat(value)
    except ValueError:
        raise ValueError(f"{name}: {field} 不是有效日期：{value}") from None


def _is_https(value: object) -> bool:
    """Whether value is an HTTPS URL with a host"""
    if not isinstance(value, str):
        return False
    parsed = urlparse(value)
    return parsed.scheme == "https" and bool(parsed.hostname)


def _validate_entries(name: str, entries: object) -> None:
    """Reject entries that cannot become well-formed chunks"""
    if not isinstance(entries, list) or not entries:
        raise ValueError(f"{name}: entries must be a non-empty list")
    seen = set()
    for entry in entries:
        if not isinstance(entry, dict):
            raise ValueError(f"{name}: entry must be a JSON object")
        missing = sorted(REQUIRED_ENTRY_FIELDS - entry.keys())
        if missing:
            raise ValueError(f"{name}: entry missing fields: {', '.join(missing)}")
        identifier = entry["id"]
        if not isinstance(identifier, str) or not _ID_PATTERN.fullmatch(identifier) \
                or identifier in seen:
            raise ValueError(f"{name}: invalid or duplicate entry id: {identifier}")
        seen.add(identifier)
        label = f"{name}#{identifier}"
        for field in ("section", "article", "text"):
            if not isinstance(entry[field], str) or not entry[field].strip():
                raise ValueError(f"{label}: {field} must be a non-empty string")
        page = entry["page"]
        if page is not None and (not isinstance(page, str) or not page.strip()):
            raise ValueError(f"{label}: page must be null or a non-empty string")
        topics = entry["topics"]
        if not isinstance(topics, list) or not topics:
            raise ValueError(f"{label}: topics must be a non-empty list")
        unknown = [topic for topic in topics if topic not in TOPICS]
        if unknown:
            raise ValueError(f"{label}: unknown topics: {', '.join(map(str, unknown))}")
        if len(set(topics)) != len(topics):
            raise ValueError(f"{label}: duplicate topics")


def validate_documents(documents: list[KnowledgeDocument], today: date) -> None:
    """Reject cards that can never be served correctly

    Only authoring errors fail here; a rule that expires or has not started yet stays
    valid and is excluded by the retrieval filter, so the Agent does not stop serving on
    the day a card lapses

    Raises:
        ValueError: If any card has missing or malformed fields or entries, an unapproved
            or non-official source, a hash that does not match its entry texts (the
            message carries the expected value), inconsistent dates, or a review date in
            the future
    """
    seen = set()
    for document in documents:
        name = document.path.name
        metadata = document.metadata
        missing = sorted(REQUIRED_FIELDS - metadata.keys())
        if missing:
            raise ValueError(f"{name}: missing fields: {', '.join(missing)}")
        for field in ("title", "kind", "authority", "document_version"):
            if not isinstance(metadata[field], str) or not metadata[field].strip():
                raise ValueError(f"{name}: {field} must be a non-empty string")
        if metadata["kind"] != "official_rule":
            raise ValueError(f"{name}: only official_rule knowledge may be published")
        identifier = metadata["id"]
        if not isinstance(identifier, str) or not _ID_PATTERN.fullmatch(identifier) \
                or identifier in seen:
            raise ValueError(f"{name}: invalid or duplicate id")
        seen.add(identifier)
        transportation = metadata["transportation"]
        if transportation not in ALLOWED_TRANSPORT:
            raise ValueError(f"{name}: only AIR and TRAIN knowledge may be published")
        carrier_code = metadata["carrier_code"]
        if transportation == "TRAIN" and carrier_code != GENERAL_CARRIER:
            raise ValueError(f"{name}: TRAIN knowledge cannot have a carrier_code")
        if transportation == "AIR" and carrier_code not in SUPPORTED_CARRIERS | {GENERAL_CARRIER}:
            raise ValueError(f"{name}: unsupported airline carrier_code")
        if metadata["review_status"] != "approved":
            raise ValueError(f"{name}: review_status must be approved")
        source_url = metadata["source_url"]
        hostname = (urlparse(source_url).hostname or "").lower().rstrip(".") \
            if _is_https(source_url) else ""
        if not hostname or not any(
            hostname == domain or hostname.endswith(f".{domain}")
            for domain in ALLOWED_SOURCE_DOMAINS
        ):
            raise ValueError(f"{name}: source_url must be an approved HTTPS official domain")
        # 存档链接指向网页存档服务，不限官方域名，只要求 HTTPS
        if metadata["archive_url"] is not None and not _is_https(metadata["archive_url"]):
            raise ValueError(f"{name}: archive_url must be null or HTTPS")
        # 正文靠 JS 渲染的页面抓不到原文，标记后原文核对工具跳过抓取，只靠定期人工复核
        if metadata.get("source_check", MANUAL_SOURCE_CHECK) != MANUAL_SOURCE_CHECK:
            raise ValueError(f'{name}: source_check must be omitted or "{MANUAL_SOURCE_CHECK}"')
        _validate_entries(name, metadata["entries"])
        source_hash = metadata["source_hash"]
        if not isinstance(source_hash, str) or not _HASH_PATTERN.fullmatch(source_hash):
            raise ValueError(f"{name}: source_hash must be a SHA-256 hex digest")
        expected = source_fingerprint(metadata)
        if source_hash != expected:
            # 直接给出期望值，贡献者复核正文后照抄即可，不必自己计算
            raise ValueError(
                f"{name}: source_hash does not match reviewed entries, expected {expected}"
            )
        effective = _parse_date(name, "effective_from", metadata["effective_from"])
        reviewed = _parse_date(name, "reviewed_at", metadata["reviewed_at"])
        review_due = _parse_date(name, "review_due", metadata["review_due"])
        effective_to = _parse_date(name, "effective_to", metadata["effective_to"], nullable=True)
        if reviewed > today:
            raise ValueError(f"{name}: reviewed_at 不能晚于今天")
        if effective_to is not None and effective_to < effective:
            raise ValueError(f"{name}: effective_to 不能早于 effective_from")
        if review_due < reviewed:
            raise ValueError(f"{name}: review_due 不能早于 reviewed_at")


def date_notices(
    documents: list[KnowledgeDocument], today: date,
) -> tuple[list[str], list[str]]:
    """Return ids of cards past their review date and of cards not in force today"""
    overdue, inactive = [], []
    for document in documents:
        metadata = document.metadata
        if date.fromisoformat(metadata["review_due"]) < today:
            overdue.append(metadata["id"])
        effective_to = metadata["effective_to"]
        if date.fromisoformat(metadata["effective_from"]) > today or (
            effective_to and date.fromisoformat(effective_to) < today
        ):
            inactive.append(metadata["id"])
    return overdue, inactive
