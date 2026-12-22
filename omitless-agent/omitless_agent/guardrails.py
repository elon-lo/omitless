"""Output guardrails: citation integrity checks and deterministic hard rules"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass
from decimal import Decimal

from .models import (
    AgentRequest,
    ComplianceNotice,
    KnowledgeChunk,
    RecommendationItem,
    RecommendationOutput,
)

# 人群固定顺序，规范化后的组合按此排列
TRAVELER_GROUPS = (
    ("ADULT", "adult_count"), ("CHILD", "child_count"),
    ("INFANT", "infant_count"), ("ELDERLY", "elderly_count"),
)
MAX_QUANTITY = 99
NOTE_MAX_CHARS = 600

# 以下两条是针对模型说法打的内容补丁，命中后判为校验失败并进入修复
# 正则只能覆盖已知的说法，等有了生成质量评测集，再决定改成 few-shot 示例还是删除
# 儿童身形不同，不能穿成人的衣裤鞋袜；系统提示词已禁止，模型仍会写"儿童可复用成人备用裤"来压低件数
CHILD_REUSES_ADULT_CLOTHING = re.compile(
    r"儿童.*(?:复用|共用|借用).*成人.*(?:裤|衣|短裤|长裤|鞋|袜)|复用成人.*(?:裤|衣|短裤|长裤|鞋|袜)"
)
# "不复用成人衣物""避免让儿童复用"是在照提示词说正确的话；匹配前删去紧贴动词的否定说法，
# 否定写法逐个列出而不放任意间隔，"衣物不足时可借用成人T恤"里的"不"不算否定
NEGATED_REUSE = re.compile(
    r"(?:不[要能宜应可得必需]?|勿|禁止|严禁|避免|无需|无须)(?:让|与成人|和成人)?(?:儿童|孩子)?"
    r"(?:复用|共用|借用)"
)
# 自驾没有检索运输规则，说明里出现民航或铁路规定只能是模型凭记忆编的
CAR_CITES_TRANSPORT_RULES = re.compile(
    r"民航|航空规|铁路规|随身携带限制|托运限制|航司规定|安检扣留"
)
# 合规提醒里的数字必须照抄所引原文；中文数字只在后接量词或单位时换算，
# 避免"一律""统一"这类词被当成数字
CHINESE_DIGITS = {
    "一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7, "八": 8, "九": 9,
}
CHINESE_SMALL_UNITS = {"十": 10, "百": 100, "千": 1000}
# 以数字或"十"开头，"零件""万一"不算数字；"五千克"是 5 千克，"千"后接"克"时不并入数字
CHINESE_NUMBER = re.compile(
    r"([一二两三四五六七八九十](?:[零一二两三四五六七八九十百万]|千(?!克))*)"
    r"(?=周岁|岁|件|块|个|瓶|支|只|名|人|位|张|次|倍|套|袋|盒|小盒|罐"
    r"|台|节|天|日|小时|周|千克|公斤|克|升|毫升|厘米|毫米|米|英寸|磅|瓦时|瓦特小时|毫安时|%)"
)
# "百分之五十"按"五十%"处理，与原文的 50% 比对
PERCENT_WORDS = re.compile(
    r"百分之(\d+(?:\.\d+)?|[一二两三四五六七八九十][零一二两三四五六七八九十百千]*)"
)
# 带物理单位的数字连同单位比对，同一单位的不同写法归一；件数和不带单位的数字只比对数值
PHYSICAL_UNITS = {
    "wh": "Wh", "瓦时": "Wh", "瓦特小时": "Wh", "mah": "mAh", "毫安时": "mAh",
    "ml": "ml", "毫升": "ml", "l": "L", "升": "L",
    "kg": "kg", "千克": "kg", "公斤": "kg",
    "g": "g", "克": "g", "lb": "lb", "lbs": "lb", "磅": "lb",
    "cm": "cm", "厘米": "cm", "mm": "mm", "毫米": "mm", "英寸": "in",
    "%": "%", "周岁": "岁", "岁": "岁",
}
NUMBER = r"\d+(?:\.\d+)?"
_UNITS = "|".join(sorted(map(re.escape, PHYSICAL_UNITS), key=len, reverse=True))
# 区间和尺寸只在最后一个数后写单位（100-160Wh、20×40×55厘米），前面的数沿用这个单位
QUANTITY = re.compile(
    rf"({NUMBER}(?:\s*(?:-|~|～|至|到|—|–|×|\*|x)\s*{NUMBER})*)\s*(?:({_UNITS})(?![a-z]))?"
)
# 提醒正文里的列表序号（1. 2、）不是规则数字
LIST_MARKER = re.compile(r"(?:^|(?<=[\s。；;：:]))\d{1,2}[.、)](?!\d)")
ISO_DATE = re.compile(r"\d{4}-\d{2}-\d{2}")


# 降级码：有合规提醒没有通过校验，已改为只展示所引原文，或因没有可展示的原文而删除
NOTICE_UNVERIFIED = "NOTICE_UNVERIFIED"
# 降级后的提醒用固定文案替换模型写的摘要，文案里没有数字，不会有对不上原文的数字
DEGRADED_NOTICE_TEXT = "AI 摘要未通过官方原文核对，请直接查看下方所引原文。"
# 标题本身含原文没有的数字时换成固定标题
DEGRADED_NOTICE_TITLE = "请查看官方原文"
# 修复提示最多列出的问题数，与输出结构错误的上限一致
MAX_REPAIR_PROBLEMS = 5


@dataclass(frozen=True)
class NoticeProblem:
    """Why one compliance notice cannot stay as the model wrote it

    Attributes:
        index: Position of the notice in the output
        reason: The problem, also sent in a repair hint
        degradable: Whether the notice cites a selected entry, so it can stay with the fixed
            text in place of the model's summary; otherwise it is dropped
    """

    index: int
    reason: str
    degradable: bool = False


@dataclass(frozen=True)
class OutputReview:
    """Problems found in one output

    Attributes:
        notice_problems: One per compliance notice that cannot stay as written; such a
            notice is degraded or dropped on its own and never fails the plan
        output_problems: Problems only a new generation can fix, in order of appearance
    """

    notice_problems: list[NoticeProblem]
    output_problems: list[str]

    def repair_hint(self) -> str:
        """Every problem for the repair prompt, plan-wide ones first, at most MAX_REPAIR_PROBLEMS"""
        reasons = self.output_problems + [problem.reason for problem in self.notice_problems]
        hint = "；".join(reasons[:MAX_REPAIR_PROBLEMS])
        if len(reasons) > MAX_REPAIR_PROBLEMS:
            hint += f"；另有 {len(reasons) - MAX_REPAIR_PROBLEMS} 处"
        return hint


def review_output(
    request: AgentRequest,
    output: RecommendationOutput,
    chunks: list[KnowledgeChunk],
) -> OutputReview:
    """Check one output against the safety and citation rules, normalizing audiences in place

    Problems are collected rather than raised one at a time, so a repair hears about all of
    them. A compliance notice's problem is reported against that notice so the caller can
    degrade or drop just the notice

    Args:
        request: Original travel recommendation request
        output: Generated recommendation output to check
        chunks: Official knowledge chunks selected for this request

    Returns:
        The problems found; both lists are empty when the output passes
    """
    available = {chunk.source_id: chunk for chunk in chunks}
    notice_problems = [
        problem
        for index, notice in enumerate(output.compliance_notices)
        if (problem := _notice_problem(request, index, notice, available))
    ]
    output_problems: list[str] = []
    present = present_groups(request)
    for item in output.items:
        note = item.recommendation_note
        if note and CHILD_REUSES_ADULT_CLOTHING.search(NEGATED_REUSE.sub("", note)):
            output_problems.append(f"「{item.name}」：严禁跨人群让儿童复用成人合身衣物或鞋袜")
        if "ALL" in item.audience:
            if len(set(item.audience)) > 1:
                output_problems.append(f"「{item.name}」的适用人群 ALL 不能与其他人群组合")
            else:
                item.audience = ["ALL"]
        elif not set(item.audience) <= set(present):
            output_problems.append(
                f"「{item.name}」的适用人群只能为 ALL 或本次出行实际存在的 "
                "ADULT、CHILD、INFANT、ELDERLY 组合"
            )
        else:
            ordered = [group for group in present if group in item.audience]
            item.audience = ["ALL"] if ordered == present else ordered
    if request.transportation == "CAR" and any(
        CAR_CITES_TRANSPORT_RULES.search(text)
        for text in [item.recommendation_note or "" for item in output.items] + output.packing_tips
    ):
        output_problems.append("自驾场景不能在说明或建议中引用航空铁路运输规定")
    return OutputReview(notice_problems, output_problems)


def _notice_problem(
    request: AgentRequest,
    index: int,
    notice: ComplianceNotice,
    available: dict[str, KnowledgeChunk],
) -> NoticeProblem | None:
    """Why a compliance notice cannot stay as written, or None when it can"""
    if request.transportation == "CAR":
        return NoticeProblem(index, f"合规提醒「{notice.title}」：自驾场景不生成运输合规提醒")
    # 引用由图按 sourceId 从本次选出的条目生成，这里只需确认至少剩下一条
    cited = _cited_entries(notice, available)
    if not cited:
        return NoticeProblem(index, f"合规提醒「{notice.title}」必须引用本次选出的官方条目")
    unsupported = unsupported_numbers(f"{notice.title}\n{notice.text}", cited)
    if unsupported:
        reason = (
            f"合规提醒「{notice.title}」中的数字 {'、'.join(unsupported)} 在所引官方原文中找不到，"
            "数字、单位和条件须照抄原文"
        )
        return NoticeProblem(index, reason, degradable=True)
    return None


def _cited_entries(
    notice: ComplianceNotice, available: dict[str, KnowledgeChunk],
) -> list[KnowledgeChunk]:
    return [available[c.source_id] for c in notice.citations if c.source_id in available]


def settle_notices(
    output: RecommendationOutput, review: OutputReview, chunks: list[KnowledgeChunk],
) -> list[dict[str, str]]:
    """Degrade or drop the notices the review rejected, returning one record per notice

    A degradable notice keeps its citations and, when its title alone passes the numeric
    check, its title; the model's summary gives way to DEGRADED_NOTICE_TEXT and the page
    shows the cited text instead. A notice citing no selected entry has no text to show and
    is dropped. Either way no number missing from the cited text stays in the plan

    Returns:
        Records in generationMeta.droppedNotices form; action is DEGRADED or DROPPED
    """
    available = {chunk.source_id: chunk for chunk in chunks}
    problems = {problem.index: problem for problem in review.notice_problems}
    records: list[dict[str, str]] = []
    kept: list[ComplianceNotice] = []
    for index, notice in enumerate(output.compliance_notices):
        problem = problems.get(index)
        if problem is None:
            kept.append(notice)
            continue
        action = "DEGRADED" if problem.degradable else "DROPPED"
        records.append({"title": notice.title, "reason": problem.reason, "action": action})
        if problem.degradable:
            cited = _cited_entries(notice, available)
            title = notice.title
            if unsupported_numbers(title, cited):
                title = DEGRADED_NOTICE_TITLE
            kept.append(ComplianceNotice(
                title=title, text=DEGRADED_NOTICE_TEXT, verified=False,
                citations=[chunk.citation() for chunk in cited],
            ))
    output.compliance_notices = kept
    return records


def unsupported_numbers(text: str, chunks: list[KnowledgeChunk]) -> list[str]:
    """Numbers in text that the cited entries do not support, in order of appearance

    A number with a physical unit needs the same value and unit in an entry's text; a count
    or a bare number needs the value there. Card metadata supports a number only when the
    text quotes it whole: the document version, the section or article label, or an
    effective date written as 2017-01-01 or 2017年1月1日. List markers such as "1." are
    not rule numbers
    """
    text = unicodedata.normalize("NFKC", text)
    quotable = {quoted for chunk in chunks for quoted in _quotable_metadata(chunk)}
    for quoted in sorted(quotable, key=len, reverse=True):
        text = text.replace(quoted, " ")
    found = {quantity for chunk in chunks for quantity in _quantities(chunk.content)}
    values = {value for value, _ in found}
    missing = [
        f"{value}{unit or ''}"
        for value, unit in _quantities(LIST_MARKER.sub(" ", text), lone_one=False)
        if ((value, unit) not in found if unit else value not in values)
    ]
    return list(dict.fromkeys(missing))


def _quotable_metadata(chunk: KnowledgeChunk) -> list[str]:
    """Card metadata a notice may quote whole, after NFKC

    Labels made only of digits are left out, and so are pages: quoting a page "3" would
    erase every 3 in the notice
    """
    labels = [
        label for label in (chunk.document_version, chunk.section, chunk.article)
        if label and not label.strip().isdigit()
    ]
    dates = [
        form for value in (chunk.effective_from, chunk.effective_to, chunk.document_version)
        for form in _date_forms(value)
    ]
    return [unicodedata.normalize("NFKC", value) for value in labels + dates]


def _date_forms(value: str | None) -> list[str]:
    """An ISO date as a notice may write it"""
    if not value or not ISO_DATE.fullmatch(value):
        return []
    year, month, day = value.split("-")
    return [value, f"{year}年{int(month)}月{int(day)}日", f"{year}年{month}月{day}日"]


def _quantities(text: str, lone_one: bool = True) -> list[tuple[str, str | None]]:
    """(value, unit) pairs in text after NFKC, lower case and counted Chinese numerals

    The unit is a PHYSICAL_UNITS value, or None for counts and bare numbers. A lone 一 reads
    as 1 only when lone_one is set: official text writes 限带一件 as a limit, while generated
    text mostly means 一个包 or 一件外套
    """
    text = unicodedata.normalize("NFKC", text).lower()
    text = PERCENT_WORDS.sub(r"\1%", text)
    text = CHINESE_NUMBER.sub(lambda match: _chinese_number(match.group(1), lone_one), text)
    pairs: list[tuple[str, str | None]] = []
    for match in QUANTITY.finditer(text):
        unit = PHYSICAL_UNITS[match.group(2)] if match.group(2) else None
        pairs += [
            (format(Decimal(value).normalize(), "f"), unit)
            for value in re.findall(NUMBER, match.group(1))
        ]
    return pairs


def _chinese_number(numeral: str, lone_one: bool = True) -> str:
    """Convert a Chinese numeral below 1e8, leaving ranges like 三四 as written"""
    if numeral == "一" and not lone_one:
        return numeral
    total = section = digit = 0
    # 已读到、还没乘上十百千的个位数；两个个位数相连是"三四件"这类约数
    pending = False
    for char in numeral:
        if char in CHINESE_DIGITS:
            if pending:
                return numeral
            digit, pending = CHINESE_DIGITS[char], True
        elif char == "零":
            digit, pending = 0, False
        elif char in CHINESE_SMALL_UNITS:
            section += (digit if pending else 1) * CHINESE_SMALL_UNITS[char]
            digit, pending = 0, False
        else:
            total += (section + digit) * 10000
            section, digit, pending = 0, 0, False
    return str(total + section + digit)


@dataclass(frozen=True)
class ItemMatcher:
    """Recognizes an item by category or by a name containing one of the aliases"""

    categories: tuple[str, ...] = ()
    aliases: tuple[str, ...] = ()
    excluded: tuple[str, ...] = ()

    def matches(self, item: RecommendationItem) -> bool:
        """Whether the item belongs to this group; excluded wording overrides aliases"""
        if item.category in self.categories:
            return True
        name = _normalize(item.name)
        if any(_normalize(alias) in name for alias in self.excluded):
            return False
        return any(_normalize(alias) in name for alias in self.aliases)


@dataclass(frozen=True)
class RequiredItem:
    """Item a trip must contain; added with a note stating why when the model omits it"""

    rule_id: str
    name: str
    category: str
    note: str
    groups: tuple[str, ...]
    matcher: ItemMatcher
    per_guardian: bool = False


# 硬规则只收能写成确定条件的规则；刀具看刃长、液体看容积，交给合规提醒说明
ID_DOCUMENT = RequiredItem(
    "id-document", "身份证件", "ID_CARD",
    "系统补入：民航与铁路均需实名核验，每位成人或老人携带本人有效身份证件。",
    ("ADULT", "ELDERLY"),
    ItemMatcher(
        categories=("ID_CARD",),
        aliases=("证件", "身份证", "护照", "通行证", "台胞证", "户口簿"),
        # 收纳证件的袋子、卡套不是证件本身
        excluded=("证件袋", "证件套", "证件夹", "证件包", "卡套"),
    ),
    per_guardian=True,
)
DRIVING_LICENSE = RequiredItem(
    "driving-license", "驾驶证", "ID_CARD",
    "系统补入：自驾出行，驾车人须随身携带本人驾驶证。",
    ("ADULT", "ELDERLY"),
    ItemMatcher(aliases=("驾驶证", "驾照")),
)
CHRONIC_MEDICATION = RequiredItem(
    "chronic-medication", "长期用药", "MEDICINE",
    "系统补入：你选择了长期用药，请按行程天数备足并随身携带。",
    ("ADULT", "CHILD", "INFANT", "ELDERLY"),
    ItemMatcher(aliases=("长期用药", "长期服用", "处方药", "慢性病", "慢病", "降压药", "降血压",
                         "降糖药", "降血糖", "胰岛素")),
)
INFANT_CARE = RequiredItem(
    "infant-care", "婴幼儿随身护理用品", "BABY_CARE",
    "系统补入：有婴儿同行，尿不湿、湿巾、奶粉等按途中用量随身准备。",
    ("INFANT",),
    ItemMatcher(
        categories=("BABY_CARE",),
        aliases=("婴幼儿随身护理用品", "尿不湿", "纸尿裤", "尿片", "奶粉", "奶瓶", "辅食",
                 "婴儿用品", "婴幼儿用品"),
    ),
)
PREGNANCY_RECORDS = RequiredItem(
    "pregnancy-records", "孕期检查资料", "OTHER",
    "系统补入：你选择了孕期，请随身携带产检记录或孕妇健康手册，便于就医及按承运方要求出示。",
    ("ADULT",),
    ItemMatcher(aliases=("孕期检查资料", "产检", "孕检", "孕妇健康手册", "母子健康手册")),
)
# 儿童和婴儿乘飞机、火车同样需要本人证件；成人证件的人群只写成人或老人时，孩子的证件算遗漏
MINOR_ID_RULE = "minor-id-document"
MINOR_ID_NOTE = (
    "系统补入：{groups}乘坐飞机或火车同样需要本人有效身份证件，可携带户口簿、身份证或出生医学证明。"
)
AIR_CARRY_ON_ONLY_RULE = "air-lithium-battery"
# 航空硬规则和铁路、航空的物品依据角标共用以下匹配
SPARE_BATTERY_ITEMS = ItemMatcher(
    categories=("POWERBANK",),
    aliases=("充电宝", "移动电源", "备用电池", "锂电池", "相机电池", "无人机电池"),
    # 内置电池的设备不受备用电池限制，不能因名称里有"锂电池"就挪动；
    # 收纳袋不是电池本身，评测中模型写过"充电宝与数据线收纳袋"；收纳盒可能装着电池，不排除
    excluded=("含锂电池", "内置电池", "收纳袋", "收纳包"),
)
AIR_CARRY_ON_ONLY_NOTE = "民航规定充电宝和备用锂电池不能托运，须随身携带。"
AIR_PROHIBITED_RULE = "air-fire-source"
FIRE_SOURCE_ITEMS = ItemMatcher(aliases=("打火机", "点烟器", "防风火机", "火柴"))
LIQUID_ITEMS = ItemMatcher(
    categories=("SKINCARE", "TOILETRIES"),
    aliases=("化妆品", "护肤品", "防晒霜", "防晒乳", "喷雾", "香水", "发胶", "摩丝", "啫喱",
             "洗发水", "洗发露", "沐浴露", "牙膏", "剃须膏", "卸妆", "乳液", "爽肤水", "花露水",
             "驱蚊液", "指甲油"),
    excluded=("湿巾",),
)
ALCOHOL_ITEMS = ItemMatcher(
    aliases=("白酒", "红酒", "葡萄酒", "啤酒", "黄酒", "米酒", "洋酒", "威士忌", "白兰地",
             "伏特加", "清酒", "果酒", "酒类"),
    # 名称里有"酒"字的消毒用品不是酒精饮料
    excluded=("酒精湿巾", "酒精棉", "消毒"),
)
# 刀具用词从严，指甲刀、剃须刀这类理容工具不算
SHARP_ITEMS = ItemMatcher(
    aliases=("刀具", "水果刀", "小刀", "折叠刀", "军刀", "多功能刀", "剪刀", "菜刀", "美工刀",
             "餐刀"),
)
# 能否随身看刃长，写不成禁带规则；有托运时放进行李，长短刀具都合规。说明不写具体刃长，
# 因为挂上的依据条目不一定写了这个数，写了反而可能被删句
AIR_SHARP_RULE = "air-sharp-items"
AIR_SHARP_NOTE = "民航禁止随身携带超过规定刃长的日用刀具，放入托运行李。"
# 民航局 2025-06-28 起禁止没有 3C 标识、标识不清晰或被召回的充电宝乘坐境内航班，这类最常在安检被扣；
# 不交给模型写提醒、再看提醒能否通过核对：选中的电池条目提到 3C 时，充电宝必挂该条目并补一句说明，
# 说明里的"3"出自该条目原文。只有民航条目提到 3C；相机、无人机等备用电池不在这条规定内，只认充电宝
AIR_POWER_BANK_3C_RULE = "air-power-bank-3c"
POWER_BANK_ITEMS = ItemMatcher(aliases=("充电宝", "移动电源"), excluded=("收纳袋", "收纳包"))
POWER_BANK_3C_KEYWORD = "3C"
POWER_BANK_3C_NOTE = (
    "没有 3C 标识、3C 标识不清晰或属于被召回型号、批次的充电宝不能带上境内航班，出发前请检查。"
)
WHEELCHAIR_ITEMS = ItemMatcher(aliases=("轮椅",))


@dataclass(frozen=True)
class RuleTopic:
    """Items a rule topic governs, and the words an entry must mention to back them

    Keywords are in priority order; an entry mentioning an earlier keyword, or the same
    keyword nearer its start, is the more specific source for the item. Once the topic
    backs an item, the topics it supersedes are skipped for that item
    """

    topic: str
    matcher: ItemMatcher
    keywords: tuple[str, ...]
    supersedes: tuple[str, ...] = ()


# 轮椅主题排在最前：通用电池条目写明"电动轮椅使用的锂电池另有规定"，选中轮椅条目时不再挂电池条目
RULE_TOPICS = (
    RuleTopic("MOBILITY", WHEELCHAIR_ITEMS, ("轮椅",), supersedes=("BATTERY",)),
    RuleTopic("BATTERY", SPARE_BATTERY_ITEMS, ("充电宝", "备用电池", "锂电池")),
    RuleTopic("LIQUID", LIQUID_ITEMS, ("化妆品", "液态物品")),
    RuleTopic("ALCOHOL", ALCOHOL_ITEMS, ("酒精饮料", "酒类")),
    RuleTopic("SHARP", SHARP_ITEMS, ("日用刀具",)),
    RuleTopic("FIRE", FIRE_SOURCE_ITEMS, ("打火机", "火柴")),
)
MAX_RULE_CITATIONS = 2
# 物品说明按句处理：句号、分号、问号、叹号或换行结束一句，标点留在句内
SENTENCE = re.compile(r"[^。；;！？!?\n]+[。；;！？!?]?")


def required_items(request: AgentRequest) -> list[RequiredItem]:
    """Required items whose condition the trip meets"""
    required: list[RequiredItem] = []
    if request.transportation in {"AIR", "TRAIN"}:
        required.append(ID_DOCUMENT)
    if request.transportation == "CAR":
        required.append(DRIVING_LICENSE)
    if "CHRONIC_MEDICATION" in request.special_needs:
        required.append(CHRONIC_MEDICATION)
    if request.infant_count > 0:
        required.append(INFANT_CARE)
    if "PREGNANCY" in request.special_needs:
        required.append(PREGNANCY_RECORDS)
    return required


def minor_id_document(
    request: AgentRequest, items: list[RecommendationItem],
) -> RecommendationItem | None:
    """The identity document item for children and infants an AIR or TRAIN trip lacks, or None

    An identity document covers a group when its audience is ALL or names the group, so the
    adults' documents listed for ADULT or ELDERLY leave the minors uncovered
    """
    if request.transportation not in {"AIR", "TRAIN"}:
        return None
    missing = [
        (group, label, count)
        for group, label, count in (
            ("CHILD", "儿童", request.child_count), ("INFANT", "婴儿", request.infant_count),
        )
        if count > 0 and not any(
            ID_DOCUMENT.matcher.matches(item) and {"ALL", group} & set(item.audience)
            for item in items
        )
    ]
    if not missing:
        return None
    labels = "、".join(label for _, label, _ in missing)
    return RecommendationItem(
        section="ESSENTIAL_CARRY", name=f"{labels}有效身份证件", category="ID_CARD",
        quantity=min(MAX_QUANTITY, sum(count for _, _, count in missing)),
        recommendationNote=MINOR_ID_NOTE.format(groups=labels),
        audience=audience_for(request, tuple(group for group, _, _ in missing)),
    )


def present_groups(request: AgentRequest) -> list[str]:
    """Traveler groups with at least one person, in the fixed order"""
    return [group for group, field in TRAVELER_GROUPS if getattr(request, field) > 0]


def audience_for(request: AgentRequest, groups: tuple[str, ...]) -> list[str]:
    """Audience in the normalized form the output guardrail produces"""
    present = present_groups(request)
    ordered = [group for group in present if group in groups]
    if not ordered or ordered == present:
        return ["ALL"]
    return ordered


def apply_hard_rules(
    request: AgentRequest,
    items: list[RecommendationItem],
    chunks: list[KnowledgeChunk],
) -> tuple[list[RecommendationItem], list[dict[str, str]]]:
    """Apply the hard rules to copies of the items

    Runs after citation checks pass. Applying the rules to their own result changes
    nothing, so a repaired or re-saved plan never accumulates duplicate items. chunks are
    the entries selected for the trip; a power bank cites the one stating the 3C rule

    Returns:
        Adjusted item copies, and one record per adjustment in generationMeta form
    """
    adjustments: list[dict[str, str]] = []
    kept: list[RecommendationItem] = []
    three_c = _three_c_entry(chunks)
    for original in items:
        item = original.model_copy(deep=True)
        if request.transportation == "AIR" and FIRE_SOURCE_ITEMS.matches(item):
            adjustments.append(_adjustment(AIR_PROHIBITED_RULE, "REMOVED", item.name))
            continue
        if (
            request.transportation == "AIR" and item.section == "IN_LUGGAGE"
            and SPARE_BATTERY_ITEMS.matches(item)
        ):
            item.section = "ESSENTIAL_CARRY"
            item.recommendation_note = _append_note(
                item.recommendation_note, AIR_CARRY_ON_ONLY_NOTE,
            )
            adjustments.append(_adjustment(AIR_CARRY_ON_ONLY_RULE, "MOVED", item.name))
        # 只带随身行李时没有托运可放，交给合规提醒说明刃长限制
        if (
            request.transportation == "AIR" and request.baggage_mode != "CARRY_ON_ONLY"
            and item.section != "IN_LUGGAGE" and SHARP_ITEMS.matches(item)
        ):
            item.section = "IN_LUGGAGE"
            item.recommendation_note = _append_note(item.recommendation_note, AIR_SHARP_NOTE)
            adjustments.append(_adjustment(AIR_SHARP_RULE, "MOVED", item.name))
        if three_c is not None and POWER_BANK_ITEMS.matches(item) and _cite_3c(item, three_c):
            adjustments.append(_adjustment(AIR_POWER_BANK_3C_RULE, "NOTED", item.name))
        kept.append(item)
    for required in required_items(request):
        if any(required.matcher.matches(item) for item in kept):
            continue
        quantity = request.adult_count + request.elderly_count if required.per_guardian else 1
        kept.append(RecommendationItem(
            section="ESSENTIAL_CARRY", name=required.name, category=required.category,
            quantity=max(1, min(MAX_QUANTITY, quantity)), recommendationNote=required.note,
            audience=audience_for(request, required.groups),
        ))
        adjustments.append(_adjustment(required.rule_id, "ADDED", required.name))
    minor_id = minor_id_document(request, kept)
    if minor_id is not None:
        kept.append(minor_id)
        adjustments.append(_adjustment(MINOR_ID_RULE, "ADDED", minor_id.name))
    return kept, adjustments


def attach_rule_citations(
    items: list[RecommendationItem],
    chunks: list[KnowledgeChunk],
) -> list[RecommendationItem]:
    """Cite the selected entries behind wheelchair, battery, liquid, alcohol, sharp and fire items

    Runs after the hard rules, so a battery they moved carries its source too. Model
    citations stay in front; applying this to its own result changes nothing

    Returns:
        Item copies, each with at most MAX_RULE_CITATIONS rule citations added
    """
    cited_items = []
    for original in items:
        item = original.model_copy(deep=True)
        cited = {citation.source_id for citation in item.citations}
        for chunk in _rule_chunks(item, chunks):
            if chunk.source_id not in cited:
                item.citations.append(chunk.citation())
                cited.add(chunk.source_id)
        cited_items.append(item)
    return cited_items


def remove_unsupported_note_sentences(
    items: list[RecommendationItem],
    chunks: list[KnowledgeChunk],
) -> tuple[list[RecommendationItem], list[dict[str, str]]]:
    """Drop note sentences stating a physical quantity the item's cited entries lack

    Runs after the rule citations are attached, so it checks the note the page shows next
    to those citations. Counts and bare numbers stay: a note sizes quantities for the group,
    which official text never does. Applying this to its own result changes nothing

    Returns:
        Item copies, and one record per removed sentence in generationMeta form
    """
    entries = {chunk.source_id: chunk for chunk in chunks}
    removed: list[dict[str, str]] = []
    checked: list[RecommendationItem] = []
    for original in items:
        item = original.model_copy(deep=True)
        cited = [entries[c.source_id] for c in item.citations if c.source_id in entries]
        if cited and item.recommendation_note:
            supported = {
                quantity
                for chunk in cited for quantity in _quantities(chunk.content) if quantity[1]
            }
            sentences = SENTENCE.findall(item.recommendation_note)
            kept = []
            for sentence in sentences:
                numbers = list(dict.fromkeys(
                    f"{value}{unit}" for value, unit in _quantities(sentence, lone_one=False)
                    if unit and (value, unit) not in supported
                ))
                if numbers:
                    removed.append({
                        "itemName": item.name, "numbers": "、".join(numbers),
                        "sentence": sentence.strip(),
                    })
                else:
                    kept.append(sentence)
            if len(kept) < len(sentences):
                item.recommendation_note = "".join(kept).strip() or None
        checked.append(item)
    return checked, removed


def _rule_chunks(item: RecommendationItem, chunks: list[KnowledgeChunk]) -> list[KnowledgeChunk]:
    """The entries that back the item, best first

    An entry qualifies when it covers a topic the item belongs to and mentions the alias
    found in the item name or one of the topic keywords. General rules come before carrier
    rules; then the alias in the item name beats topic keywords, and an earlier mention
    beats a later one, which keeps an e-cigarette clause off a power bank. A topic that
    backs the item skips the topics it supersedes, so a wheelchair battery cites the
    wheelchair rule rather than the battery rules that defer to it
    """
    name = _normalize(item.name)
    ranked = []
    superseded: set[str] = set()
    for rule in RULE_TOPICS:
        if rule.topic in superseded or not rule.matcher.matches(item):
            continue
        words = [alias for alias in rule.matcher.aliases if _normalize(alias) in name]
        words += rule.keywords
        backed = False
        for chunk in chunks:
            if rule.topic not in chunk.topics:
                continue
            mentions = [
                (rank, chunk.content.find(word))
                for rank, word in enumerate(words) if word in chunk.content
            ]
            if mentions:
                ranked.append(((bool(chunk.carrier_code), min(mentions), chunk.position), chunk))
                backed = True
        if backed:
            superseded.update(rule.supersedes)
    ranked.sort(key=lambda entry: entry[0])
    best: list[KnowledgeChunk] = []
    for _, chunk in ranked:
        if all(chunk.source_id != chosen.source_id for chosen in best):
            best.append(chunk)
    return best[:MAX_RULE_CITATIONS]


def _three_c_entry(chunks: list[KnowledgeChunk]) -> KnowledgeChunk | None:
    """The selected battery entry stating the 3C rule, general rules before carrier rules"""
    entries = [
        chunk for chunk in chunks
        if "BATTERY" in chunk.topics and POWER_BANK_3C_KEYWORD in chunk.content
    ]
    return min(entries, key=lambda chunk: (bool(chunk.carrier_code), chunk.position), default=None)


def _cite_3c(item: RecommendationItem, entry: KnowledgeChunk) -> bool:
    """Cite the 3C entry on a power bank and state the rule; True when the note changed

    A note that already mentions 3C keeps its own wording
    """
    if all(citation.source_id != entry.source_id for citation in item.citations):
        item.citations.append(entry.citation())
    note = unicodedata.normalize("NFKC", item.recommendation_note or "").upper()
    if POWER_BANK_3C_KEYWORD in note:
        return False
    item.recommendation_note = _append_note(item.recommendation_note, POWER_BANK_3C_NOTE)
    return True


def _normalize(text: str) -> str:
    return text.replace(" ", "").replace("　", "").lower()


def _append_note(current: str | None, note: str) -> str:
    if not current:
        return note
    if note in current:
        return current
    separator = "" if current.endswith("。") else "。"
    merged = f"{current}{separator}{note}"
    return merged if len(merged) <= NOTE_MAX_CHARS else note


def _adjustment(rule_id: str, action: str, item_name: str) -> dict[str, str]:
    return {"ruleId": rule_id, "action": action, "itemName": item_name}
