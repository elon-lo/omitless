import re
from datetime import date, timedelta

import pytest

from omitless_agent.guardrails import (
    DEGRADED_NOTICE_TEXT,
    DEGRADED_NOTICE_TITLE,
    apply_hard_rules,
    attach_rule_citations,
    remove_unsupported_note_sentences,
    review_output,
    settle_notices,
    unsupported_numbers,
)
from omitless_agent.models import (
    AgentRequest,
    ComplianceNotice,
    KnowledgeChunk,
    RecommendationItem,
    RecommendationOutput,
)
from omitless_agent.retrieval.knowledge import chunk_documents, load_documents


def trip(transportation="AIR", **overrides):
    payload = {
        "requestId": "00000000-0000-0000-0000-000000000001",
        "departureCity": {"code": "110000", "name": "北京", "locationId": "101010100"},
        "destinationCity": {"code": "460200", "name": "三亚", "locationId": "101310201"},
        "destinationLatitude": 18.2533,
        "destinationLongitude": 109.5083,
        "tripPurpose": "TOURISM",
        "adultCount": 2,
        "childCount": 1,
        "infantCount": 0,
        "elderlyCount": 0,
        "startDate": (date.today() + timedelta(days=1)).isoformat(),
        "travelDays": 3,
        "transportation": transportation,
        "airline": "CA" if transportation == "AIR" else None,
        "specialNeeds": [],
    }
    payload.update(overrides)
    return AgentRequest.model_validate(payload)


def item(name, section="ESSENTIAL_CARRY", category="OTHER", note=None, citations=(),
         audience=("ALL",)):
    return RecommendationItem(
        section=section, name=name, category=category, quantity=1, audience=list(audience),
        recommendationNote=note, citations=list(citations),
    )


def identity():
    # 航空和铁路都要求证件，其他规则的用例先放好证件，避免证件补入干扰断言
    return item("身份证", category="ID_CARD")


def driving_license():
    # 自驾要求驾驶证，其他规则的自驾用例先放好驾驶证，避免驾驶证补入干扰断言
    return item("驾驶证", category="ID_CARD")


# 每条硬规则一组：命中、不命中、自驾三种情形各给出行程、输入清单和期望的调整记录
CASES = {
    "驾驶证": {
        "hit": (trip("CAR"), [item("手机")], [("driving-license", "ADDED", "驾驶证")]),
        "miss": (trip("CAR"), [item("驾照")], []),
        "air": (trip("AIR"), [identity()], []),
    },
    "身份证件": {
        "hit": (
            trip("TRAIN"), [item("手机")],
            [
                ("id-document", "ADDED", "身份证件"),
                ("minor-id-document", "ADDED", "儿童有效身份证件"),
            ],
        ),
        "miss": (trip("AIR"), [item("护照")], []),
        "pouch": (
            trip("TRAIN"), [item("证件袋")],
            [
                ("id-document", "ADDED", "身份证件"),
                ("minor-id-document", "ADDED", "儿童有效身份证件"),
            ],
        ),
        "car": (trip("CAR"), [driving_license(), item("手机")], []),
    },
    "儿童与婴儿证件": {
        "hit": (
            trip("TRAIN", infantCount=1),
            [item("身份证", category="ID_CARD", audience=["ADULT"]), item("纸尿裤")],
            [("minor-id-document", "ADDED", "儿童、婴儿有效身份证件")],
        ),
        "miss": (
            trip("AIR"),
            [item("身份证", category="ID_CARD", audience=["ADULT"]),
             item("户口簿", category="ID_CARD", audience=["CHILD"])],
            [],
        ),
        "car": (trip("CAR"), [driving_license(), item("手机")], []),
    },
    "充电宝与备用锂电池": {
        "hit": (
            trip("AIR"),
            [identity(), item("充电宝", "IN_LUGGAGE"), item("相机备用电池", "IN_LUGGAGE")],
            [("air-lithium-battery", "MOVED", "充电宝"),
             ("air-lithium-battery", "MOVED", "相机备用电池")],
        ),
        "miss": (
            trip("AIR"),
            [identity(), item("充电宝"), item("含锂电池的电动牙刷", "IN_LUGGAGE")],
            [],
        ),
        "pouch": (
            trip("AIR"),
            [identity(), item("充电宝与数据线收纳袋", "IN_LUGGAGE", category="BACKPACK")],
            [],
        ),
        "car": (trip("CAR"), [driving_license(), item("充电宝", "IN_LUGGAGE")], []),
    },
    "打火机与火柴": {
        "hit": (
            trip("AIR"), [identity(), item("打火机"), item("火柴", "IN_LUGGAGE")],
            [("air-fire-source", "REMOVED", "打火机"), ("air-fire-source", "REMOVED", "火柴")],
        ),
        "miss": (trip("TRAIN"), [identity(), item("打火机")], []),
        "car": (trip("CAR"), [driving_license(), item("打火机")], []),
    },
    "刀具": {
        "hit": (
            trip("AIR", baggageMode="CHECKED"),
            [
                identity(), item("水果刀"),
                item("折叠剪刀", "WEARABLE"), item("美工刀", "IN_LUGGAGE"),
            ],
            [("air-sharp-items", "MOVED", "水果刀"), ("air-sharp-items", "MOVED", "折叠剪刀")],
        ),
        # 行李方式未定时同样放进行李；指甲刀、剃须刀不是刀具
        "undecided": (
            trip("AIR"), [identity(), item("便携餐刀"), item("指甲刀"), item("剃须刀")],
            [("air-sharp-items", "MOVED", "便携餐刀")],
        ),
        "miss": (trip("AIR", baggageMode="CARRY_ON_ONLY"), [identity(), item("水果刀")], []),
        "train": (trip("TRAIN"), [identity(), item("水果刀")], []),
        "car": (trip("CAR"), [driving_license(), item("水果刀")], []),
    },
    "长期用药": {
        "hit": (
            trip("AIR", specialNeeds=["CHRONIC_MEDICATION"]), [identity(), item("常用药品")],
            [("chronic-medication", "ADDED", "长期用药")],
        ),
        "miss": (
            trip("AIR", specialNeeds=["CHRONIC_MEDICATION"]), [identity(), item("降压药")], [],
        ),
        # 评测中模型写过“降血压药”，硬规则没认出又补了一项“长期用药”
        "synonym": (
            trip("AIR", specialNeeds=["CHRONIC_MEDICATION"]), [identity(), item("降血压药")], [],
        ),
        "car": (
            trip("CAR", specialNeeds=["CHRONIC_MEDICATION"]),
            [driving_license(), item("常用药品")],
            [("chronic-medication", "ADDED", "长期用药")],
        ),
    },
    "婴幼儿护理用品": {
        "hit": (
            trip("AIR", infantCount=1), [identity()],
            [("infant-care", "ADDED", "婴幼儿随身护理用品")],
        ),
        "miss": (trip("AIR", infantCount=1), [identity(), item("纸尿裤")], []),
        "car": (
            trip("CAR", infantCount=1), [driving_license(), item("手机")],
            [("infant-care", "ADDED", "婴幼儿随身护理用品")],
        ),
    },
    "孕期检查资料": {
        "hit": (
            trip("TRAIN", specialNeeds=["PREGNANCY"]), [identity()],
            [("pregnancy-records", "ADDED", "孕期检查资料")],
        ),
        "miss": (trip("TRAIN", specialNeeds=["PREGNANCY"]), [identity(), item("产检报告")], []),
        "car": (
            trip("CAR", specialNeeds=["PREGNANCY"]), [driving_license(), item("手机")],
            [("pregnancy-records", "ADDED", "孕期检查资料")],
        ),
    },
}
SCENARIOS = [
    pytest.param(*CASES[rule][kind], id=f"{rule}-{kind}")
    for rule in CASES for kind in CASES[rule]
]


def records(expected):
    return [{"ruleId": rule, "action": action, "itemName": name} for rule, action, name in expected]


@pytest.mark.parametrize("request_value,items,expected", SCENARIOS)
def test_hard_rule_records_exactly_the_expected_adjustments(request_value, items, expected):
    _, adjustments = apply_hard_rules(request_value, items, [])
    assert adjustments == records(expected)


@pytest.mark.parametrize("request_value,items,expected", SCENARIOS)
def test_hard_rules_change_nothing_when_applied_again(request_value, items, expected):
    del expected
    once, _ = apply_hard_rules(request_value, items, [])
    twice, adjustments = apply_hard_rules(request_value, once, [])
    assert adjustments == []
    assert [value.model_dump() for value in twice] == [value.model_dump() for value in once]


def test_added_identity_documents_count_guardians_and_name_their_audience():
    items, _ = apply_hard_rules(trip("AIR", adultCount=2, elderlyCount=1), [item("手机")], [])
    added = next(value for value in items if value.name == "身份证件")
    assert (added.name, added.section, added.category) == ("身份证件", "ESSENTIAL_CARRY", "ID_CARD")
    assert (added.quantity, added.audience) == (3, ["ADULT", "ELDERLY"])
    assert added.recommendation_note.startswith("系统补入")


def test_added_driving_license_is_one_for_the_drivers():
    items, _ = apply_hard_rules(trip("CAR", childCount=0, elderlyCount=1), [item("手机")], [])
    added = items[-1]
    assert (added.name, added.section, added.category) == ("驾驶证", "ESSENTIAL_CARRY", "ID_CARD")
    assert (added.quantity, added.audience) == (1, ["ALL"])
    assert added.recommendation_note.startswith("系统补入")


def test_added_minor_documents_count_only_the_uncovered_groups():
    adult_id = item("身份证", category="ID_CARD", audience=["ADULT"])
    items, _ = apply_hard_rules(
        trip("TRAIN", childCount=2, infantCount=1), [adult_id, item("纸尿裤")], [],
    )
    added = items[-1]
    assert (added.name, added.section, added.category) == (
        "儿童、婴儿有效身份证件", "ESSENTIAL_CARRY", "ID_CARD",
    )
    assert (added.quantity, added.audience) == (3, ["CHILD", "INFANT"])
    assert added.recommendation_note.startswith("系统补入")


def test_added_items_explain_why_and_use_audiences_the_guardrail_accepts():
    request_value = trip("AIR", infantCount=1, specialNeeds=["PREGNANCY", "CHRONIC_MEDICATION"])
    items, _ = apply_hard_rules(request_value, [identity()], [])
    added = {value.name: value for value in items[1:]}
    assert {name: value.audience for name, value in added.items()} == {
        "长期用药": ["ALL"], "婴幼儿随身护理用品": ["INFANT"], "孕期检查资料": ["ADULT"],
    }
    assert all(value.recommendation_note.startswith("系统补入") for value in added.values())


def test_moved_battery_keeps_the_model_note_and_states_the_rule():
    original = item("充电宝", "IN_LUGGAGE", note="20000mAh 以内")
    items, _ = apply_hard_rules(trip("AIR"), [identity(), original], [])
    assert items[1].recommendation_note == (
        "20000mAh 以内。民航规定充电宝和备用锂电池不能托运，须随身携带。"
    )
    assert original.section == "IN_LUGGAGE"


def test_moved_knife_keeps_the_model_note_and_states_the_rule():
    original = item("水果刀", note="路上切水果用")
    items, _ = apply_hard_rules(trip("AIR", baggageMode="CHECKED"), [identity(), original], [])
    assert items[1].section == "IN_LUGGAGE"
    assert items[1].recommendation_note == (
        "路上切水果用。民航禁止随身携带超过规定刃长的日用刀具，放入托运行李。"
    )
    assert original.section == "ESSENTIAL_CARRY"


def rule(source_id, content, topics, transportation="AIR", carrier_code="", position=0, **values):
    return KnowledgeChunk(
        source_id, "官方规则", content, f"https://example.com/{source_id}",
        transportation=transportation, carrier_code=carrier_code, topics=topics,
        position=position, **values,
    )


BATTERY_RULE = rule(
    "caac-battery",
    "充电宝、锂电池禁止作为行李托运，随身携带时有以下限定条件：1.标识全面清晰，额定能量小于或等于"
    "100Wh；2.当额定能量大于100Wh、小于或等于160Wh时必须经航空公司批准且每人限带两块。",
    ["BATTERY"], document_version="民航局公告〔2016〕6号", effective_from="2017-01-01",
)


def notice_output(text, title="充电宝携带限制", source=BATTERY_RULE):
    return RecommendationOutput(complianceNotices=[ComplianceNotice(
        title=title, text=text, citations=[source.citation()],
    )])


def notice_problems(text, title="充电宝携带限制", source=BATTERY_RULE):
    """Reasons the single notice fails the review; the rest of the output must pass"""
    review = review_output(trip("AIR"), notice_output(text, title, source), [source])
    assert review.output_problems == []
    return [problem.reason for problem in review.notice_problems]


@pytest.mark.parametrize("text", [
    "充电宝额定能量不超过100Wh可随身携带；100Wh至160Wh须经航空公司批准，每人限带2块。",
    "超过１００ｗｈ的充电宝须经航空公司批准，每人限带两块。",
    "依据民航局公告〔2016〕6号，自2017年1月1日起施行。",
    "充电宝一律不得托运。",
])
def test_notice_numbers_found_in_cited_entries_pass(text):
    assert notice_problems(text) == []


@pytest.mark.parametrize("text,title,number", [
    ("充电宝容量不超过20000mAh。", "充电宝携带限制", "20000mAh"),
    ("100Wh至160Wh须经航空公司批准，每人限带三块。", "充电宝携带限制", "3"),
    ("充电宝不能托运。", "超过300Wh禁止携带", "300Wh"),
    # 写成中文的百、千、万和百分数同样要在原文里找到
    ("液态物品每件不超过两百毫升。", "充电宝携带限制", "200ml"),
    ("充电宝容量不超过两万毫安时。", "充电宝携带限制", "20000mAh"),
    ("电量低于百分之五十时方可携带。", "充电宝携带限制", "50%"),
])
def test_notice_number_missing_from_cited_entries_is_named(text, title, number):
    [reason] = notice_problems(text, title)
    assert f"数字 {number} 在所引官方原文中找不到" in reason


NINE_C_RULE = rule(
    "9c-lithium-devices",
    "经航空公司批准，可以携带超过100wh但不超过160wh锂电池的电子设备登机。"
    "每位旅客携带此类备用锂电池不能超过两个，且不能托运。",
    ["BATTERY"], carrier_code="9C", article="10、含锂电池的电子设备",
    document_version="官网页面（访问于 2026-10-15）", effective_from="2026-10-15",
)
POWER_BANK_3C_RULE = rule(
    "caac-power-bank-3c",
    "自6月28日起禁止旅客携带没有3C标识、3C标识不清晰、被召回型号或批次的充电宝乘坐境内航班。",
    ["BATTERY"], document_version="2025-06-26 民航要闻", effective_from="2025-06-28",
)
CARRY_ON_RULE = rule(
    "3u-carry-on", "每件手提行李的三边尺寸分别不超过20×40×55厘米，且重量不超过8公斤。",
    ["BAGGAGE"], carrier_code="3U",
)


@pytest.mark.parametrize("text,source,numbers", [
    # 条款号"10、"与版本"访问于 2026-10-15"里的数字不给正文放行
    ("每位旅客最多可携带10个备用锂电池，超过15个须申报。", NINE_C_RULE, "10、15"),
    # 数值相同而单位不同：电池条目里的 100Wh 撑不起 100 毫升
    ("液体容器不超过100毫升。", BATTERY_RULE, "100ml"),
    ("额定能量不超过120Wh可随身携带。", BATTERY_RULE, "120Wh"),
])
def test_metadata_and_other_units_do_not_support_a_number(text, source, numbers):
    [reason] = notice_problems(text, source=source)
    assert f"数字 {numbers} 在所引官方原文中找不到" in reason


@pytest.mark.parametrize("text,source", [
    ("额定能量100Wh至160Wh的充电宝须经航空公司批准，每人限带2个。", BATTERY_RULE),
    ("100Wh以上、160Wh以下的须经批准，每人限带2块。", BATTERY_RULE),
    ("充电宝须放在一个随身包内，不得托运。", BATTERY_RULE),
    ("1.没有3C标识的充电宝不能带上境内航班；2.自2025年6月28日起执行。", POWER_BANK_3C_RULE),
    ("手提行李三边分别不超过20厘米、40厘米、55厘米，重量不超过8千克。", CARRY_ON_RULE),
    ("额定能量超过一百六十瓦时的充电宝禁止携带。", BATTERY_RULE),
    # "八千克"是 8 千克，不是 8000 克
    ("手提行李重量不超过八千克。", CARRY_ON_RULE),
])
def test_reworded_numbers_from_the_cited_entry_pass(text, source):
    assert notice_problems(text, source=source) == []


SENTENCES = re.compile(r"[^。；;！？!?\n]+[。；;！？!?]?")


def test_sentences_copied_from_any_published_entry_pass_when_citing_it():
    # 照抄原文的句子引用所在条目时不得误报，覆盖全部已发布的知识卡
    for chunk in chunk_documents(load_documents()):
        for sentence in SENTENCES.findall(chunk.content):
            assert unsupported_numbers(sentence, [chunk]) == [], (chunk.source_id, sentence)


POWER_BANK_RULES = [
    rule("ca-battery", "充电宝须随身携带", ["BATTERY"], carrier_code="CA", position=0),
    rule(
        "caac-e-cigarette", "内含锂电池的电子烟只能随身携带，充电宝另行规定", ["BATTERY"],
        position=1,
    ),
    rule("caac-3c", "禁止携带没有3C标识的充电宝乘坐境内航班", ["BATTERY"], position=2),
    BATTERY_RULE,
]
LIQUID_RULE = rule("caac-liquid", "航空旅行途中自用的化妆品必须同时满足三个条件", ["LIQUID"])
ALCOHOL_RULE = rule(
    "caac-alcohol", "酒精饮料禁止随身携带，作为行李托运时有以下限定条件", ["ALCOHOL"],
)
RAIL_LIGHTER_RULE = rule(
    "rail-lighters", "安全火柴不超过2小盒，普通打火机不超过2个。", ["FIRE"], transportation="TRAIN",
)
RAIL_TOILETRIES_RULE = rule(
    "rail-toiletries", "香水、花露水、喷雾、凝胶等含易燃成分的非自喷压力容器日用品", ["LIQUID"],
    transportation="TRAIN",
)


def cited_ids(items):
    return [[citation.source_id for citation in value.citations] for value in items]


def test_power_bank_cites_general_rules_that_mention_it_first():
    items = attach_rule_citations([item("充电宝", category="POWERBANK")], POWER_BANK_RULES)
    assert cited_ids(items) == [["caac-battery", "caac-3c"]]


def test_carrier_rule_is_cited_when_no_general_rule_applies():
    items = attach_rule_citations([item("充电宝", category="POWERBANK")], POWER_BANK_RULES[:1])
    assert cited_ids(items) == [["ca-battery"]]


def test_battery_moved_by_hard_rules_carries_its_source():
    moved, _ = apply_hard_rules(trip("AIR"), [identity(), item("相机备用电池", "IN_LUGGAGE")], [])
    items = attach_rule_citations(moved, [BATTERY_RULE])
    assert items[1].section == "ESSENTIAL_CARRY"
    assert cited_ids(items) == [[], ["caac-battery"]]


def test_rail_lighter_cites_the_fire_rule():
    items = attach_rule_citations([item("打火机"), item("手机")], [RAIL_LIGHTER_RULE])
    assert cited_ids(items) == [["rail-lighters"], []]


def test_alcohol_rule_skips_disinfecting_wipes():
    items = attach_rule_citations(
        [item("白酒"), item("酒精湿巾", category="TISSUE_WIPES")], [ALCOHOL_RULE],
    )
    assert cited_ids(items) == [["caac-alcohol"], []]


def test_air_skincare_cites_the_liquid_rule_but_rail_rules_need_the_named_item():
    sunscreen, perfume = item("防晒霜", category="SKINCARE"), item("香水", category="SKINCARE")
    assert cited_ids(attach_rule_citations([sunscreen, item("防晒衣")], [LIQUID_RULE])) == [
        ["caac-liquid"], [],
    ]
    assert cited_ids(attach_rule_citations([sunscreen, perfume], [RAIL_TOILETRIES_RULE])) == [
        [], ["rail-toiletries"],
    ]


def test_table_knife_cites_the_sharp_rule():
    sharp = rule("caac-sharp", "日用刀具（刀刃长度大于6厘米），如菜刀、水果刀", ["SHARP"])
    items = attach_rule_citations([item("便携餐刀"), item("指甲刀")], [sharp])
    assert cited_ids(items) == [["caac-sharp"], []]


def test_item_without_a_selected_rule_for_its_topic_gets_no_citation():
    items = attach_rule_citations([item("充电宝", category="POWERBANK")], [ALCOHOL_RULE])
    assert cited_ids(items) == [[]]


def test_model_citations_stay_first_and_attaching_again_changes_nothing():
    original = item("充电宝", category="POWERBANK", citations=[BATTERY_RULE.citation()])
    once = attach_rule_citations([original], POWER_BANK_RULES)
    twice = attach_rule_citations(once, POWER_BANK_RULES)
    assert cited_ids(once) == [["caac-battery", "caac-3c"]]
    assert [value.model_dump() for value in twice] == [value.model_dump() for value in once]
    assert len(original.citations) == 1


def test_car_trip_without_rules_gets_no_citations():
    items = attach_rule_citations([item("充电宝", category="POWERBANK"), item("白酒")], [])
    assert cited_ids(items) == [[], []]


THREE_C_NOTE = (
    "没有 3C 标识、3C 标识不清晰或属于被召回型号、批次的充电宝不能带上境内航班，出发前请检查。"
)


def test_power_bank_cites_the_3c_entry_and_states_the_rule():
    chunks = [BATTERY_RULE, POWER_BANK_3C_RULE]
    items, adjustments = apply_hard_rules(
        trip("AIR"), [identity(), item("充电宝", "IN_LUGGAGE"), item("相机备用电池")], chunks,
    )
    assert items[1].recommendation_note == (
        "民航规定充电宝和备用锂电池不能托运，须随身携带。" + THREE_C_NOTE
    )
    # 相机、无人机等备用电池不在 3C 规定内
    assert cited_ids(items) == [[], ["caac-power-bank-3c"], []]
    assert adjustments == records([
        ("air-lithium-battery", "MOVED", "充电宝"), ("air-power-bank-3c", "NOTED", "充电宝"),
    ])
    again, more = apply_hard_rules(trip("AIR"), items, chunks)
    assert more == []
    assert [value.model_dump() for value in again] == [value.model_dump() for value in items]


def test_power_bank_note_already_stating_3c_keeps_its_wording():
    original = item("充电宝", note="选有 3c 标识的充电宝。")
    items, adjustments = apply_hard_rules(trip("AIR"), [identity(), original], [POWER_BANK_3C_RULE])
    assert items[1].recommendation_note == "选有 3c 标识的充电宝。"
    assert cited_ids(items) == [[], ["caac-power-bank-3c"]]
    assert adjustments == []


def test_3c_rule_needs_a_selected_3c_entry_and_skips_pouches():
    pouch = item("充电宝收纳袋", category="BACKPACK")
    without_entry, adjustments = apply_hard_rules(
        trip("AIR"), [identity(), item("充电宝")], [BATTERY_RULE],
    )
    assert (without_entry[1].recommendation_note, cited_ids(without_entry), adjustments) == (
        None, [[], []], [],
    )
    with_entry, adjustments = apply_hard_rules(
        trip("AIR"), [identity(), pouch], [POWER_BANK_3C_RULE],
    )
    assert (with_entry[1].recommendation_note, cited_ids(with_entry), adjustments) == (
        None, [[], []], [],
    )


@pytest.mark.parametrize("airline", [None, "CA", "MU", "CZ", "HU", "9C", "3U", "ZH", "MF", "SC"])
def test_power_bank_cites_the_published_3c_entry_for_every_airline(airline):
    # 按生产顺序跑硬规则、依据角标和删句；只靠依据角标排序时，通用电池条目排在前面，3C 条目挂不上
    chunks = [
        chunk for chunk in chunk_documents(load_documents())
        if chunk.transportation == "AIR" and chunk.carrier_code in ("", airline)
        and "BATTERY" in chunk.topics
    ]
    request_value = trip("AIR", airline=airline)
    items, _ = apply_hard_rules(
        request_value, [identity(), item("充电宝", category="POWERBANK")], chunks,
    )
    items = attach_rule_citations(items, chunks)
    items, removed = remove_unsupported_note_sentences(items, chunks)
    assert "cn-air-caac-power-bank-3c-3c-recall" in cited_ids(items)[1]
    assert items[1].recommendation_note == THREE_C_NOTE
    assert removed == []


WHEELCHAIR_RULE = rule(
    "caac-wheelchair-battery",
    "电动轮椅或类似代步工具中的锂电池，额定功率不得超过300Wh，并且最多可携带一个额定功率不超过"
    "300Wh或两个额定功率分别不超过160Wh的备用电池。",
    ["MOBILITY"],
)
WALKING_STICK_RULE = rule("caac-walking-stick", "普通拐杖可随身携带也可托运", ["MOBILITY"])


def test_wheelchair_items_cite_the_wheelchair_rule_instead_of_battery_rules():
    # 通用电池条目写明"电动轮椅使用的锂电池另有规定"，轮椅条目选中时不再挂电池与电子烟条目
    chunks = [*POWER_BANK_RULES, WALKING_STICK_RULE, WHEELCHAIR_RULE]
    items = attach_rule_citations(
        [item("轮椅备用锂电池", category="POWERBANK"), item("电动轮椅", category="HEALTH_CARE")],
        chunks,
    )
    assert cited_ids(items) == [["caac-wheelchair-battery"], ["caac-wheelchair-battery"]]


def test_wheelchair_battery_falls_back_to_battery_rules_without_the_wheelchair_rule():
    items = attach_rule_citations([item("轮椅备用锂电池", category="POWERBANK")], [BATTERY_RULE])
    assert cited_ids(items) == [["caac-battery"]]


def test_wheelchair_battery_note_quoting_the_wheelchair_rule_stays():
    note = "最多可携带一个额定功率不超过300Wh或两个分别不超过160Wh的备用电池，需做好单个保护。"
    cited = attach_rule_citations(
        [item("轮椅备用锂电池", category="POWERBANK", note=note)], [BATTERY_RULE, WHEELCHAIR_RULE],
    )
    items, removed = remove_unsupported_note_sentences(cited, [BATTERY_RULE, WHEELCHAIR_RULE])
    assert (items[0].recommendation_note, removed) == (note, [])


def test_note_sentence_with_a_quantity_missing_from_the_cited_rule_is_removed():
    power_bank = item(
        "充电宝",
        category="POWERBANK",
        note="20000mAh 以内可随身携带。放在随身包外侧，方便安检取出。",
        citations=[BATTERY_RULE.citation()],
    )
    items, removed = remove_unsupported_note_sentences([power_bank], [BATTERY_RULE])
    assert items[0].recommendation_note == "放在随身包外侧，方便安检取出。"
    assert removed == [
        {"itemName": "充电宝", "numbers": "20000mAh", "sentence": "20000mAh 以内可随身携带。"},
    ]
    assert power_bank.recommendation_note.startswith("20000mAh")


@pytest.mark.parametrize("note,citations", [
    # 原文写明的数字连同单位
    ("额定能量不超过100Wh可随身携带。", [BATTERY_RULE.citation()]),
    # 说明里的件数是按同行人数估算的，原文不会写，不查
    ("按每两位成人1个估算，全组共享补电。", [BATTERY_RULE.citation()]),
    # 没有挂官方角标的物品不查
    ("20000mAh 以内可随身携带。", []),
])
def test_supported_counted_or_uncited_notes_stay(note, citations):
    original = item("充电宝", category="POWERBANK", note=note, citations=citations)
    items, removed = remove_unsupported_note_sentences([original], [BATTERY_RULE])
    assert (items[0].recommendation_note, removed) == (note, [])


def test_note_left_empty_becomes_null_and_a_second_pass_changes_nothing():
    original = item(
        "充电宝",
        category="POWERBANK",
        note="容量不超过20000mAh",
        citations=[BATTERY_RULE.citation()],
    )
    once, removed = remove_unsupported_note_sentences([original], [BATTERY_RULE])
    twice, again = remove_unsupported_note_sentences(once, [BATTERY_RULE])
    assert once[0].recommendation_note is None and len(removed) == 1
    assert again == []
    assert [value.model_dump() for value in twice] == [value.model_dump() for value in once]


def test_review_collects_every_problem_and_keeps_notice_problems_apart():
    output = RecommendationOutput(
        items=[item("上衣", audience=["ELDERLY"]), item("备用长裤", note="儿童可复用成人备用裤")],
        complianceNotices=[
            ComplianceNotice(
                title="充电宝携带限制", text="每人限带三块。", citations=[BATTERY_RULE.citation()],
            ),
            ComplianceNotice(title="随身液体", text="液体须符合规定。"),
        ],
    )
    review = review_output(trip("AIR"), output, [BATTERY_RULE])
    assert len(review.output_problems) == 2
    assert [problem.index for problem in review.notice_problems] == [0, 1]
    # 数字对不上原文的可以降级，没有引用选中条目的没有原文可展示
    assert [problem.degradable for problem in review.notice_problems] == [True, False]
    hint = review.repair_hint()
    for expected in ("上衣", "备用长裤", "数字 3", "随身液体"):
        assert expected in hint


@pytest.mark.parametrize("note,flagged", [
    ("儿童可复用成人备用裤", True),
    # 否定词在另一个分句，不抵消前面的违规
    ("儿童可复用成人备用裤，无需额外多带", True),
    # "不足"里的"不"不是否定
    ("儿童衣物不足时可借用成人外衣", True),
    # 一句否定、一句违规，仍算违规
    ("儿童不能复用成人鞋子，可复用成人袜子", True),
    ("儿童衣物单独准备，不复用成人衣物", False),
    ("避免让儿童复用成人衣裤", False),
    ("儿童鞋袜单独准备，不要共用成人鞋袜", False),
])
def test_child_clothing_check_ignores_negated_reuse(note, flagged):
    output = RecommendationOutput(items=[identity(), item("儿童衣物", note=note)])
    problems = review_output(trip("AIR"), output, []).output_problems
    assert any("复用成人" in problem for problem in problems) == flagged


def test_repair_hint_names_at_most_five_problems():
    output = RecommendationOutput(items=[item(f"物品{n}", audience=["ELDERLY"]) for n in range(7)])
    hint = review_output(trip("AIR"), output, []).repair_hint()
    assert hint.count("适用人群") == 5
    assert hint.endswith("另有 2 处")


def test_settling_notices_degrades_unsupported_numbers_and_drops_uncited_ones():
    output = RecommendationOutput(complianceNotices=[
        ComplianceNotice(
            title="充电宝携带限制", text="每人限带三块。", citations=[BATTERY_RULE.citation()],
        ),
        ComplianceNotice(title="随身液体", text="液体须符合规定。"),
        ComplianceNotice(
            title="充电宝不得托运", text="充电宝不得托运。", citations=[BATTERY_RULE.citation()],
        ),
    ])
    review = review_output(trip("AIR"), output, [BATTERY_RULE])
    records = settle_notices(output, review, [BATTERY_RULE])
    degraded, kept = output.compliance_notices
    assert (degraded.title, degraded.text, degraded.verified) == (
        "充电宝携带限制", DEGRADED_NOTICE_TEXT, False,
    )
    assert [citation.source_id for citation in degraded.citations] == ["caac-battery"]
    assert (kept.title, kept.text, kept.verified) == ("充电宝不得托运", "充电宝不得托运。", True)
    reasons = [problem.reason for problem in review.notice_problems]
    assert records == [
        {"title": "充电宝携带限制", "reason": reasons[0], "action": "DEGRADED"},
        {"title": "随身液体", "reason": reasons[1], "action": "DROPPED"},
    ]


def test_degraded_notice_replaces_a_title_holding_an_unsupported_number():
    output = notice_output("充电宝不能托运。", title="超过300Wh禁止携带")
    review = review_output(trip("AIR"), output, [BATTERY_RULE])
    [record] = settle_notices(output, review, [BATTERY_RULE])
    [notice] = output.compliance_notices
    assert (notice.title, notice.text) == (DEGRADED_NOTICE_TITLE, DEGRADED_NOTICE_TEXT)
    # 记录保留模型写的标题，评测据此取回原文复核
    assert (record["title"], record["action"]) == ("超过300Wh禁止携带", "DEGRADED")


def test_degraded_notice_passes_the_check_it_failed():
    output = notice_output("充电宝容量不超过20000mAh。")
    settle_notices(output, review_output(trip("AIR"), output, [BATTERY_RULE]), [BATTERY_RULE])
    assert review_output(trip("AIR"), output, [BATTERY_RULE]).notice_problems == []
    assert unsupported_numbers(f"{DEGRADED_NOTICE_TITLE}\n{DEGRADED_NOTICE_TEXT}", []) == []


def test_car_notices_are_notice_problems_not_plan_problems():
    output = RecommendationOutput(
        complianceNotices=[ComplianceNotice(title="随身液体", text="自驾不受液体限制。")],
    )
    review = review_output(trip("CAR"), output, [])
    assert review.output_problems == []
    assert len(review.notice_problems) == 1
    assert settle_notices(output, review, [])[0]["action"] == "DROPPED"
    assert output.compliance_notices == []
