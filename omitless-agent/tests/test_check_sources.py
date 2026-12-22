import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "evaluation"))

from check_sources import (  # noqa: E402
    MISSING,
    UNREACHABLE,
    VERIFIED,
    card_status,
    decode_html,
    html_text,
    is_readable_chinese,
    missing_entries,
    normalize,
)


def entry(identifier, text):
    return {"id": identifier, "text": text}


def test_normalize_unifies_width_and_drops_all_whitespace():
    assert normalize("１００Ｗｈ，\n 不得　托运") == "100Wh,不得托运"


def test_html_text_skips_scripts_and_styles():
    html = (
        "<html><head><style>p{}</style><script>var a = '充电宝';</script></head>"
        "<body><p>充电宝&amp;锂电池</p><p>不得<b>托运</b></p></body></html>"
    )
    assert html_text(html) == "充电宝&锂电池\n不得\n托运"


def test_entry_matches_across_line_breaks_and_fullwidth_digits():
    source = "第一条\n额定能量超过 100Wh 但不超过\n１６０Wh 的，经航空公司批准后方可携带。"
    entries = [entry("001", "额定能量超过100Wh但不超过160Wh的，经航空公司批准后方可携带。")]
    assert missing_entries(entries, source) == []


def test_paraphrased_entry_is_reported_missing():
    source = "额定能量超过100Wh但不超过160Wh的，经航空公司批准后方可携带。"
    entries = [
        entry("001", "经航空公司批准后方可携带"),
        entry("002", "100Wh 至 160Wh 须经航司批准"),
    ]
    assert card_status(entries, source) == (MISSING, ["002"])


def test_all_entries_found_is_verified():
    assert card_status([entry("001", "不得托运")], "充电宝不得托运") == (VERIFIED, [])


def test_failed_fetch_or_empty_text_needs_manual_review():
    entries = [entry("001", "不得托运")]
    assert card_status(entries, None) == (UNREACHABLE, [])
    assert card_status(entries, " \n ") == (UNREACHABLE, [])


def test_pdf_text_layer_without_unicode_mapping_is_not_readable():
    assert is_readable_chinese("民航旅客限制随身携带或托运物品目录（一）锐器")
    assert not is_readable_chinese("ℿ㝘᫳ა䭾ݤ䮽䏙ᥨፔᝄឆ䓾➗৯Ⱌᒃ̭ઽ⺮₏䮼䏘ᥧፓѳजВ")
    assert not is_readable_chinese("")


def test_undeclared_gbk_page_is_decoded():
    content = "民航局公告".encode("gbk")
    assert decode_html(content, None) == "民航局公告"
    assert decode_html("民航局".encode(), None) == "民航局"
