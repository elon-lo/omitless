package com.yu.omitless.assistant.tool;

import com.yu.omitless.assistant.AssistantFixtures;
import com.yu.omitless.assistant.domain.vo.AssistantProposalVO;
import com.yu.omitless.assistant.enums.AssistantProposalType;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.PackingItemState;
import com.yu.omitless.plan.enums.SectionType;
import dev.langchain4j.exception.ToolErrorVisibleToLlmException;
import dev.langchain4j.invocation.InvocationParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证提议工具的服务端校验
 *
 * @author elonlo
 * @since 0.1.0
 */
class PlanEditToolsTest {
    /**
     * 被测工具
     */
    private final PlanEditTools tools = new PlanEditTools();
    /**
     * 本轮台账, 上限 3 条
     */
    private final ProposalLedger ledger = new ProposalLedger(AssistantFixtures.plan(), 3);
    /**
     * 携带台账的调用参数
     */
    private final InvocationParameters parameters = InvocationParameters.from(ProposalLedger.PARAMETER_KEY, ledger);

    @Test
    void editProposalKeepsOnlyChangedFieldsAndNoNote() {
        AssistantProposalVO proposal = tools.proposeEditItem("4", " 上衣 ", SectionType.IN_LUGGAGE, 2,
                List.of(ItemAudience.ADULT), PackingItemState.SKIPPED, ItemCategory.TOP, "只带随身行李，少带一件", parameters);

        assertEquals(AssistantProposalType.EDIT, proposal.getType());
        assertEquals("4", proposal.getItemId());
        assertEquals("上衣", proposal.getCurrentName());
        PatchPackingItemDTO expected = new PatchPackingItemDTO();
        expected.setQuantity(2);
        expected.setState(PackingItemState.SKIPPED);
        assertEquals(expected, proposal.getEdit());
        assertNull(proposal.getEdit().getRecommendationNote());
    }

    @Test
    void addProposalNormalizesAudienceAndTruncatesLongReasons() {
        AssistantProposalVO proposal = tools.proposeAddItem(" 泳衣 ", SectionType.IN_LUGGAGE, 3,
                List.of(ItemAudience.CHILD, ItemAudience.ADULT), ItemCategory.OTHER, "海".repeat(80), parameters);

        assertEquals(AssistantProposalType.ADD, proposal.getType());
        assertNull(proposal.getItemId());
        assertEquals("泳衣", proposal.getAdd().getName());
        assertEquals(List.of(ItemAudience.ALL), proposal.getAdd().getAudience());
        assertNull(proposal.getAdd().getRecommendationNote());
        assertEquals(60, proposal.getReason().length());
    }

    @Test
    void unknownItemIsRejectedWithAHintAndDoesNotUseTheQuota() {
        assertRejected("清单里没有 itemId=999", () -> tools.proposeEditItem("999", null, null, null, null,
                PackingItemState.SKIPPED, null, "不带", parameters));
        assertRejected("清单里没有 itemId=null", () -> tools.proposeEditItem(null, null, null, null, null,
                PackingItemState.SKIPPED, null, "不带", parameters));
        assertFalse(ledger.full());
    }

    @Test
    void audienceOutsideTheTripIsRejectedWithTheActualTravelers() {
        ToolErrorVisibleToLlmException error = assertThrows(ToolErrorVisibleToLlmException.class,
                () -> tools.proposeEditItem("4", null, null, null, List.of(ItemAudience.ELDERLY), null, null, "加一位老人", parameters));
        assertTrue(error.getMessage().contains("成人 2、儿童 1、婴儿 0、老人 0"), error.getMessage());
        assertTrue(error.getMessage().contains("重新生成计划"), error.getMessage());
        assertRejected("全员不能与其他人群组合", () -> tools.proposeAddItem("帽子", SectionType.WEARABLE, 1,
                List.of(ItemAudience.ALL, ItemAudience.CHILD), null, "防晒", parameters));
    }

    @Test
    void sameItemCanBeProposedOnlyOncePerTurnButARejectedCallCanBeRetried() {
        assertRejected("适用人群必须来自本次出行", () -> tools.proposeEditItem("3", null, null, null,
                List.of(ItemAudience.INFANT), null, null, "婴儿用", parameters));
        // 被拒的调用不记入台账, 模型改正后可以再次提议同一件物品
        tools.proposeEditItem("3", null, null, null, null, PackingItemState.SKIPPED, null, "不带防晒", parameters);

        assertRejected("本轮已经提议修改过「防晒霜」", () -> tools.proposeEditItem("3", null, null, 2, null, null, null,
                "多带一支", parameters));
    }

    @Test
    void sameNameCanBeProposedForAddingOnlyOncePerTurn() {
        tools.proposeAddItem("泳衣", SectionType.IN_LUGGAGE, 1, List.of(ItemAudience.ALL), null, "海边", parameters);

        assertRejected("本轮已经提议新增过「泳衣」", () -> tools.proposeAddItem(" 泳衣 ", SectionType.IN_LUGGAGE, 1,
                List.of(ItemAudience.CHILD), null, "孩子也要", parameters));
    }

    @Test
    void proposalsBeyondTheLimitAreRejected() {
        tools.proposeEditItem("2", null, null, 2, null, null, null, "多带一个", parameters);
        tools.proposeEditItem("3", null, null, null, null, PackingItemState.SKIPPED, null, "不带", parameters);
        tools.proposeAddItem("泳衣", SectionType.IN_LUGGAGE, 1, List.of(ItemAudience.ALL), null, "海边", parameters);

        assertRejected("本轮提议已达上限 3 条", () -> tools.proposeEditItem("4", null, null, 1, null, null, null,
                "少带", parameters));
    }

    @Test
    void invalidOrPointlessProposalsAreRejected() {
        assertRejected("这次调用没有改变「充电宝」的任何字段", () -> tools.proposeEditItem("2", "充电宝",
                SectionType.ESSENTIAL_CARRY, 1, List.of(ItemAudience.ALL), PackingItemState.TO_PACK, ItemCategory.POWERBANK,
                "随身携带", parameters));
        assertRejected("清单里已有「防晒霜」（itemId=3）", () -> tools.proposeAddItem("防晒霜", SectionType.IN_LUGGAGE, 1,
                List.of(ItemAudience.ALL), null, "防晒", parameters));
        assertRejected("物品名称不能为空", () -> tools.proposeAddItem(" ", SectionType.IN_LUGGAGE, 1,
                List.of(ItemAudience.ALL), null, "补充", parameters));
        assertRejected("物品名称不能为空且不超过 80 字", () -> tools.proposeEditItem("4", "衣".repeat(81), null, null, null,
                null, null, "改名", parameters));
        assertRejected("数量须在 1 到 99 之间", () -> tools.proposeAddItem("泳衣", SectionType.IN_LUGGAGE, 0,
                List.of(ItemAudience.ALL), null, "海边", parameters));
        assertRejected("请指定清单分区", () -> tools.proposeAddItem("泳衣", null, 1, List.of(ItemAudience.ALL), null,
                "海边", parameters));
        assertRejected("请选择适用人群", () -> tools.proposeAddItem("泳衣", SectionType.IN_LUGGAGE, 1, null, null,
                "海边", parameters));
        assertRejected("请写明提议理由", () -> tools.proposeEditItem("4", null, null, 1, null, null, null, " ", parameters));
    }

    /**
     * 断言工具拒绝调用, 且回传给模型的原因包含指定文字
     */
    private static void assertRejected(String expected, Executable call) {
        ToolErrorVisibleToLlmException error = assertThrows(ToolErrorVisibleToLlmException.class, call);
        assertTrue(error.getMessage().contains(expected), error.getMessage());
    }
}
