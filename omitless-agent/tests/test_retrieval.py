import json
import logging
import re
import shutil
from datetime import date, timedelta
from pathlib import Path

import pytest
from qdrant_client import QdrantClient
from qdrant_client.models import Distance, PointStruct, VectorParams

from omitless_agent.models import AgentRequest, KnowledgeChunk
from omitless_agent.retrieval import search
from omitless_agent.retrieval.index import chunk_payload, rebuild
from omitless_agent.retrieval.knowledge import (
    KNOWLEDGE_DIR,
    SUPPORTED_CARRIERS,
    KnowledgeDocument,
    chunk_documents,
    date_notices,
    load_documents,
    source_fingerprint,
    today_cn,
    validate_documents,
)
from omitless_agent.retrieval.search import QdrantRetriever
from omitless_agent.retrieval.topics import RESIDENT_TOPICS

ROOT = Path(__file__).resolve().parents[2]


@pytest.fixture
def rebuilds(monkeypatch):
    """Chunk counts of every collection rebuild startup performs"""
    calls = []

    def recording_rebuild(client, collection, chunks, fingerprint):
        calls.append(len(chunks))
        return rebuild(client, collection, chunks, fingerprint)

    monkeypatch.setattr(search, "rebuild", recording_rebuild)
    return calls


def request(transportation="AIR", airline="CA", **overrides):
    return AgentRequest.model_validate({
        "requestId": "00000000-0000-0000-0000-000000000001",
        "departureCity": {"code": "110000", "name": "北京", "locationId": "101010100"},
        "destinationCity": {"code": "460200", "name": "三亚", "locationId": "101310201"},
        "destinationLatitude": 18.2533,
        "destinationLongitude": 109.5083,
        "tripPurpose": "TOURISM",
        "adultCount": 1,
        "childCount": 0,
        "infantCount": 0,
        "elderlyCount": 0,
        "startDate": (date.today() + timedelta(days=1)).isoformat(),
        "travelDays": 1,
        "transportation": transportation,
        "airline": airline,
        **overrides,
    })


def rule(source_id, content="content", **fields):
    values = {
        "transportation": "AIR", "effective_from": "2026-01-01", "topics": ["BATTERY"], **fields,
    }
    return KnowledgeChunk(source_id, "Rule", content, "https://example.com", **values)


def retriever_over(chunks):
    """Retriever on an in-memory collection holding the given chunks in list order"""
    for position, chunk in enumerate(chunks):
        chunk.position = position
    client = QdrantClient(":memory:")
    rebuild(client, "t", chunks, "fp")
    return QdrantRetriever(client=client, collection="t")


@pytest.fixture
def knowledge_copy(tmp_path):
    target = tmp_path / "knowledge"
    shutil.copytree(KNOWLEDGE_DIR, target)
    return target


@pytest.fixture
def overdue_today() -> date:
    """晚于所有 review_due 的一天：每张知识卡都逾期复核，但仍在有效期内"""
    documents = load_documents()
    latest_due = max(date.fromisoformat(d.metadata["review_due"]) for d in documents)
    today = latest_due + timedelta(days=1)
    for d in documents:
        effective_to = d.metadata["effective_to"]
        assert effective_to is None or date.fromisoformat(effective_to) >= today, (
            f"{d.path.name} 设置了真实失效日 {effective_to}，请调整本测试的模拟日期"
        )
    return today


def test_published_knowledge_cards_are_valid():
    documents = load_documents()
    assert documents
    validate_documents(documents, date.today())


def in_force_chunks():
    today = today_cn()
    return [
        chunk for chunk in chunk_documents(load_documents())
        if date.fromisoformat(chunk.effective_from) <= today
        and (chunk.effective_to is None or date.fromisoformat(chunk.effective_to) >= today)
    ]


@pytest.mark.parametrize("transportation", ["AIR", "TRAIN"])
def test_every_resident_topic_has_a_general_rule_in_force(transportation):
    # 行李额度只有承运人条目，未选航司时本来就选不到，不要求通用条目
    resident = [topic for topic in RESIDENT_TOPICS[transportation] if topic != "BAGGAGE"]
    covered = {
        topic
        for chunk in in_force_chunks()
        if chunk.transportation == transportation and not chunk.carrier_code
        for topic in chunk.topics
    }
    assert set(resident) <= covered, f"缺少通用条目的主题：{sorted(set(resident) - covered)}"


def test_every_supported_carrier_has_rules_in_force():
    carriers = {chunk.carrier_code for chunk in in_force_chunks() if chunk.transportation == "AIR"}
    assert SUPPORTED_CARRIERS <= carriers


def card(**fields):
    """A valid card with two entries whose source_hash matches"""
    metadata = {
        "id": "rule-1", "title": "Rule", "kind": "official_rule", "authority": "CAAC",
        "transportation": "AIR", "carrier_code": "", "source_url": "https://www.caac.gov.cn/rule",
        "archive_url": None, "document_version": "2026-09-04", "effective_from": "2026-01-01",
        "effective_to": None, "reviewed_at": "2026-09-04", "review_due": "2026-12-03",
        "review_status": "approved", "source_hash": "",
        "entries": [
            {"id": "001", "section": "充电宝", "article": "6.3.8", "page": None,
             "topics": ["BATTERY"], "text": "备用电池只能随身携带"},
            {"id": "002", "section": "液态物品", "article": "（二）", "page": "3",
             "topics": ["LIQUID", "ALCOHOL"], "text": "液态物品限量携带"},
        ],
        **fields,
    }
    if not metadata["source_hash"]:
        metadata["source_hash"] = source_fingerprint(metadata)
    return KnowledgeDocument(Path("rule-1.json"), metadata)


def edit_card(path, change):
    """Apply change to the parsed card file and write it back"""
    metadata = json.loads(path.read_text(encoding="utf-8"))
    change(metadata)
    path.write_text(json.dumps(metadata, ensure_ascii=False, indent=2), encoding="utf-8")


def test_each_entry_becomes_one_chunk_with_its_own_locator():
    chunks = chunk_documents([card()])
    assert [chunk.source_id for chunk in chunks] == ["rule-1-001", "rule-1-002"]
    assert [chunk.content for chunk in chunks] == ["备用电池只能随身携带", "液态物品限量携带"]
    assert (chunks[1].section, chunks[1].article, chunks[1].page) == ("液态物品", "（二）", "3")
    assert chunks[0].authority == "CAAC"
    assert chunks[0].review_status == "approved"
    payload = chunk_payload(chunks[1], "fp")
    assert payload["corpus_fingerprint"] == "fp"
    assert payload["document_id"] == "rule-1"
    assert payload["topics"] == ["LIQUID", "ALCOHOL"]


def test_valid_card_passes_validation():
    validate_documents([card()], date(2026, 10, 15))


def test_source_check_may_only_mark_manual_review():
    validate_documents([card(source_check="manual")], date(2026, 10, 15))
    with pytest.raises(ValueError, match='source_check must be omitted or "manual"'):
        validate_documents([card(source_check="skip")], date(2026, 10, 15))


def test_unknown_topic_is_rejected():
    document = card()
    document.metadata["entries"][0]["topics"] = ["BATTERY", "WEAPON"]
    with pytest.raises(ValueError, match="rule-1.json#001: unknown topics: WEAPON"):
        validate_documents([document], date(2026, 10, 15))


def test_entry_without_topics_is_rejected():
    document = card()
    document.metadata["entries"][0]["topics"] = []
    with pytest.raises(ValueError, match="topics must be a non-empty list"):
        validate_documents([document], date(2026, 10, 15))


def test_duplicate_entry_id_is_rejected():
    document = card()
    document.metadata["entries"][1]["id"] = "001"
    with pytest.raises(ValueError, match="duplicate entry id: 001"):
        validate_documents([document], date(2026, 10, 15))


def test_hash_mismatch_reports_the_expected_value():
    document = card()
    document.metadata["entries"][0]["text"] = "未经复核改动的正文"
    expected = source_fingerprint(document.metadata)
    with pytest.raises(ValueError, match=f"expected {expected}"):
        validate_documents([document], date(2026, 10, 15))


def test_archive_url_must_be_https():
    with pytest.raises(ValueError, match="archive_url must be null or HTTPS"):
        validate_documents([card(archive_url="http://web.archive.org/x")], date(2026, 10, 15))
    validate_documents([card(archive_url="https://web.archive.org/x")], date(2026, 10, 15))


def test_review_due_cannot_precede_reviewed_at():
    document = load_documents()[0]
    reviewed = date.fromisoformat(document.metadata["reviewed_at"])
    document.metadata["review_due"] = (reviewed - timedelta(days=1)).isoformat()
    with pytest.raises(ValueError, match="review_due 不能早于 reviewed_at"):
        validate_documents([document], today=reviewed)


def test_missing_review_due_reports_the_field_name():
    document = load_documents()[0]
    document.metadata["review_due"] = None
    with pytest.raises(ValueError, match="review_due"):
        validate_documents([document], today=date.today())


def test_expired_and_future_cards_are_not_errors_but_are_reported():
    expired, future, current = load_documents()[:3]
    expired.metadata["effective_from"] = "2026-01-01"
    expired.metadata["effective_to"] = "2026-06-30"
    future.metadata["effective_from"] = "2027-01-01"
    today = max(date.fromisoformat(d.metadata["reviewed_at"]) for d in (expired, future, current))
    validate_documents([expired, future, current], today)
    overdue, inactive = date_notices([expired, future, current], today)
    assert inactive == [expired.metadata["id"], future.metadata["id"]]
    assert overdue == []


@pytest.mark.asyncio
async def test_rules_outside_the_trip_are_not_selected():
    retriever = retriever_over([
        rule("expired", effective_to="2026-10-13"),
        rule("future", effective_from="2026-10-15"),
        rule("current"),
    ])
    found = await retriever.retrieve(request(startDate="2026-10-14"))
    assert [chunk.source_id for chunk in found] == ["current"]


@pytest.mark.asyncio
async def test_rule_is_served_on_its_first_and_last_effective_day():
    retriever = retriever_over([
        rule("starts", effective_from="2026-10-14"),
        rule("ends", effective_to="2026-10-14"),
    ])
    found = await retriever.retrieve(request(startDate="2026-10-14"))
    assert {chunk.source_id for chunk in found} == {"starts", "ends"}


@pytest.mark.asyncio
async def test_rule_announced_ahead_is_selected_for_a_trip_after_it_takes_effect():
    # 新规常提前公布（3C 充电宝新规公布两天后生效）：生效前生成、生效后出发的计划必须选中
    retriever = retriever_over([rule("new", effective_from="2099-06-28")])
    found = await retriever.retrieve(request(startDate="2099-07-01"))
    assert [chunk.source_id for chunk in found] == ["new"]


@pytest.mark.asyncio
async def test_rule_lapsing_before_departure_is_not_selected():
    retriever = retriever_over([rule("old", effective_to="2099-06-30"), rule("current")])
    found = await retriever.retrieve(request(startDate="2099-07-01"))
    assert [chunk.source_id for chunk in found] == ["current"]


@pytest.mark.asyncio
async def test_trip_across_a_rule_change_gets_both_versions():
    retriever = retriever_over([
        rule("old", effective_to="2099-07-01"),
        rule("new", effective_from="2099-07-02"),
    ])
    found = await retriever.retrieve(request(startDate="2099-06-30", travelDays=3))
    assert [chunk.source_id for chunk in found] == ["old", "new"]


@pytest.mark.asyncio
async def test_selection_isolates_transportation_carrier_and_validity():
    retriever = retriever_over([
        rule("expired", effective_to="2026-12-31"),
        rule("future", effective_from="2027-01-02"),
        rule("train", transportation="TRAIN"),
        rule("air", reviewed_at="2026-09-01"),
        rule("own-carrier", carrier_code="CA"),
        rule("other-carrier", carrier_code="MU"),
    ])
    found = await retriever.retrieve(request(startDate="2027-01-01"))
    assert [chunk.source_id for chunk in found] == ["air", "own-carrier"]
    assert found[0].reviewed_at == "2026-09-01"


@pytest.mark.asyncio
async def test_selection_matches_any_request_topic():
    retriever = retriever_over([
        rule("battery", topics=["BATTERY"]),
        rule("child", topics=["CHILD"]),
        rule("child-and-liquid", topics=["CHILD", "LIQUID"]),
        rule("snow", topics=["SPORTS"]),
    ])
    adults = await retriever.retrieve(request())
    assert [chunk.source_id for chunk in adults] == ["battery", "child-and-liquid"]
    family = await retriever.retrieve(request(childCount=1))
    assert [chunk.source_id for chunk in family] == ["battery", "child", "child-and-liquid"]
    assert family[1].topics == ["CHILD"]


@pytest.mark.asyncio
async def test_selection_follows_corpus_order(knowledge_copy):
    retriever = QdrantRetriever(client=QdrantClient(":memory:"), knowledge_dir=knowledge_copy)
    await retriever.ensure_ready()
    found = await retriever.retrieve(request("TRAIN", None, childCount=1))
    positions = [chunk.position for chunk in found]
    assert positions == sorted(positions) and len(set(positions)) == len(positions)


@pytest.mark.asyncio
async def test_car_skips_retrieval():
    retriever = retriever_over([rule("air")])
    assert await retriever.retrieve(request("CAR", None)) == []


@pytest.mark.asyncio
async def test_startup_builds_the_collection_and_skips_rebuild_while_corpus_is_unchanged(
    knowledge_copy, rebuilds,
):
    client = QdrantClient(":memory:")
    await QdrantRetriever(client=client, knowledge_dir=knowledge_copy).ensure_ready()
    chunk_count = len(chunk_documents(load_documents(knowledge_copy)))
    assert rebuilds == [chunk_count]
    assert client.count("travel_compliance", exact=True).count == chunk_count

    await QdrantRetriever(client=client, knowledge_dir=knowledge_copy).ensure_ready()
    assert rebuilds == [chunk_count]


@pytest.mark.asyncio
async def test_card_edit_rebuilds_the_collection(knowledge_copy, rebuilds):
    client = QdrantClient(":memory:")
    await QdrantRetriever(client=client, knowledge_dir=knowledge_copy).ensure_ready()
    path = sorted(knowledge_copy.glob("*.json"))[0]
    due = json.loads(path.read_text(encoding="utf-8"))["review_due"]
    later = (date.fromisoformat(due) + timedelta(days=30)).isoformat()
    edit_card(path, lambda metadata: metadata.update(review_due=later))

    await QdrantRetriever(client=client, knowledge_dir=knowledge_copy).ensure_ready()
    assert len(rebuilds) == 2
    payloads = [point.payload for point in client.scroll("travel_compliance", limit=100)[0]]
    assert later in {payload["review_due"] for payload in payloads}


@pytest.mark.asyncio
async def test_collection_from_the_vector_layout_is_rebuilt_without_vectors(knowledge_copy):
    client = QdrantClient(":memory:")
    # 改为只存 payload 之前的集合：带向量，指纹按旧算法记录
    client.create_collection(
        "travel_compliance", vectors_config=VectorParams(size=2, distance=Distance.COSINE),
    )
    client.upsert("travel_compliance", [PointStruct(
        id=1, vector=[1.0, 0.0], payload={"corpus_fingerprint": "embedding-era"},
    )], wait=True)

    await QdrantRetriever(client=client, knowledge_dir=knowledge_copy).ensure_ready()
    info = client.get_collection("travel_compliance")
    assert info.config.params.vectors == {}
    assert client.count("travel_compliance", exact=True).count == len(
        chunk_documents(load_documents(knowledge_copy)),
    )


@pytest.mark.asyncio
async def test_invalid_card_stops_startup_before_touching_qdrant(knowledge_copy):
    path = sorted(knowledge_copy.glob("*.json"))[0]
    edit_card(path, lambda metadata: metadata["entries"][0].update(text="未经审核改动的内容"))
    client = QdrantClient(":memory:")
    retriever = QdrantRetriever(client=client, knowledge_dir=knowledge_copy)
    with pytest.raises(ValueError, match="source_hash does not match"):
        await retriever.ensure_ready()
    assert not client.collection_exists("travel_compliance")


@pytest.mark.asyncio
async def test_startup_lists_cards_past_review_without_blocking(
    monkeypatch, caplog, knowledge_copy, overdue_today,
):
    monkeypatch.setattr("omitless_agent.retrieval.search.today_cn", lambda: overdue_today)
    retriever = QdrantRetriever(client=QdrantClient(":memory:"), knowledge_dir=knowledge_copy)
    with caplog.at_level(logging.WARNING, logger="omitless_agent.retrieval.search"):
        await retriever.ensure_ready()
    count = len(list(knowledge_copy.glob("*.json")))
    assert f"知识卡复核逾期 count={count}" in caplog.text


def test_supported_carriers_match_java_enum():
    enum_path = ROOT / "omitless-server/src/main/java/com/yu/omitless/plan/enums/Airline.java"
    text = enum_path.read_text(encoding="utf-8")
    assert set(re.findall(r'\("([A-Z0-9]{2})",', text)) == SUPPORTED_CARRIERS


@pytest.mark.asyncio
@pytest.mark.parametrize("transportation,code", [
    *[("AIR", code) for code in sorted(SUPPORTED_CARRIERS)],
    ("AIR", None), ("TRAIN", None), ("CAR", None),
])
async def test_future_review_deadlines_keep_each_carrier_reachable(
    monkeypatch, transportation, code, overdue_today,
):
    from fake_providers import FakeGenerator, FakeWeather
    from omitless_agent.agent import RecommendationAgent

    today = overdue_today
    monkeypatch.setattr("omitless_agent.retrieval.search.today_cn", lambda: today)
    retriever = QdrantRetriever(client=QdrantClient(":memory:"))
    await retriever.ensure_ready()
    # 出发日也晚于复核日：逾期复核的知识卡仍在有效期内，照常选中
    req = request(transportation, code, startDate=today.isoformat())
    found = await retriever.retrieve(req)
    if transportation == "CAR":
        assert found == []
    else:
        assert found
        assert {chunk.transportation for chunk in found} == {transportation}
        if code in SUPPORTED_CARRIERS:
            assert {chunk.carrier_code or "" for chunk in found} == {"", code}
        elif transportation == "AIR":
            assert {chunk.carrier_code for chunk in found} == {None}
    agent = RecommendationAgent(FakeWeather(), retriever, FakeGenerator())

    output = await agent.run(req)
    # 复核逾期只在启动时告警给维护者，不进入用户可见的降级码
    assert "KNOWLEDGE_REVIEW_OVERDUE" not in output.degradation_codes

