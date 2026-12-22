package com.yu.omitless.assistant.tool;

import com.yu.omitless.assistant.domain.vo.AssistantProposalVO;
import com.yu.omitless.assistant.enums.AssistantProposalType;
import com.yu.omitless.plan.domain.dto.AddPackingItemDTO;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.PackingItemState;
import com.yu.omitless.plan.enums.SectionType;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.exception.ToolErrorVisibleToLlm;
import dev.langchain4j.exception.ToolErrorVisibleToLlmException;
import dev.langchain4j.invocation.InvocationParameters;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 清单助手工具
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class PlanEditTools {

    /**
     * 物品名称长度上限, 和清单项表一致
     */
    private static final int MAX_NAME_LENGTH = 80;

    /**
     * 理由长度上限
     */
    private static final int MAX_REASON_LENGTH = 60;

    /**
     * 提议新增一件物品
     */
    @Tool(name = "proposeAddItem", value = "提议新增一件清单物品。只生成提议，用户在面板勾选确认后才写入清单。清单里已有的物品不要新增，改用 proposeEditItem。")
    public AssistantProposalVO proposeAddItem(
        @P("物品名称，不超过 80 字") String name,
        @P("清单分区：ESSENTIAL_CARRY 随身必备，WEARABLE 出发当天穿戴，IN_LUGGAGE 行李中") SectionType section,
        @P("数量，1 到 99") Integer quantity,
        @P("适用人群：只写 ALL，或本次出行实际存在的 ADULT、CHILD、INFANT、ELDERLY 的组合") List<ItemAudience> audience,
        @P(value = "物品类别，按核心用途选择，无法归类时用 OTHER", required = false) ItemCategory category,
        @P("提议理由，不超过 60 字，只展示给用户，不写入清单") String reason,
        InvocationParameters parameters) {
        ProposalLedger ledger = ledger(parameters);
        rejectWhenFull(ledger);
        String trimmedName = validName(name);
        if (section == null) {
            throw reject("请指定清单分区");
        }
        validQuantity(quantity);
        List<ItemAudience> normalized = normalizedAudience(audience, ledger.plan());
        ledger.plan().getItems().stream().filter(item -> item.getName().equals(trimmedName)).findFirst()
            .ifPresent(item -> {
                throw reject("清单里已有「" + item.getName() + "」（itemId=" + item.getId() + "），请改用 proposeEditItem 修改它");
            });
        if (ledger.added(trimmedName)) {
            throw reject("本轮已经提议新增过「" + trimmedName + "」，同一件物品的数量与人群请合并到一次调用");
        }
        AddPackingItemDTO add = new AddPackingItemDTO();
        add.setName(trimmedName);
        add.setSection(section);
        add.setCategory(category);
        add.setQuantity(quantity);
        add.setAudience(normalized);
        AssistantProposalVO proposal = new AssistantProposalVO();
        proposal.setType(AssistantProposalType.ADD);
        proposal.setAdd(add);
        proposal.setReason(validReason(reason));
        ledger.acceptAdd(trimmedName);
        return proposal;
    }

    /**
     * 提议修改一件已有物品, 只保留与当前值不同的字段
     */
    @Tool(name = "proposeEditItem", value = "提议修改清单中已有的一件物品，只填需要改变的字段。不带某件物品时把 state 设为 SKIPPED。只生成提议，用户确认后才写入。同一件物品一轮只能提议一次，多处修改合并到一次调用里。")
    public AssistantProposalVO proposeEditItem(
        @P("计划快照中物品的 id，按字符串原样照抄") String itemId,
        @P(value = "新名称，不超过 80 字", required = false) String name,
        @P(value = "新的清单分区：ESSENTIAL_CARRY 随身必备，WEARABLE 出发当天穿戴，IN_LUGGAGE 行李中", required = false) SectionType section,
        @P(value = "新数量，1 到 99", required = false) Integer quantity,
        @P(value = "新的适用人群：只写 ALL，或本次出行实际存在的 ADULT、CHILD、INFANT、ELDERLY 的组合", required = false) List<ItemAudience> audience,
        @P(value = "新状态：TO_PACK 待准备，PACKED 已装好，SKIPPED 不带", required = false) PackingItemState state,
        @P(value = "新的物品类别", required = false) ItemCategory category,
        @P("提议理由，不超过 60 字，只展示给用户，不写入清单") String reason,
        InvocationParameters parameters) {
        ProposalLedger ledger = ledger(parameters);
        rejectWhenFull(ledger);
        // 雪花 ID 超出 JSON 安全整数范围, 按字符串收, 免得丢精度
        PackingItemVO item = ledger.findItem(itemId)
            .orElseThrow(() -> reject("清单里没有 itemId=" + itemId + " 的物品，请从计划快照的 items 中选择"));
        if (ledger.edited(itemId)) {
            throw reject("本轮已经提议修改过「" + item.getName() + "」，同一件物品的多处修改请合并到一次调用");
        }
        PatchPackingItemDTO edit = new PatchPackingItemDTO();
        if (name != null) {
            String trimmedName = validName(name);
            if (!trimmedName.equals(item.getName())) {
                edit.setName(trimmedName);
            }
        }
        if (section != null && !section.name().equals(item.getSection())) {
            edit.setSection(section);
        }
        if (quantity != null) {
            validQuantity(quantity);
            if (!quantity.equals(item.getQuantity())) {
                edit.setQuantity(quantity);
            }
        }
        if (audience != null) {
            List<ItemAudience> normalized = normalizedAudience(audience, ledger.plan());
            if (!normalized.stream().map(Enum::name).toList().equals(item.getAudience())) {
                edit.setAudience(normalized);
            }
        }
        if (state != null && !state.name().equals(item.getState())) {
            edit.setState(state);
        }
        if (category != null && !category.name().equals(item.getCategory())) {
            edit.setCategory(category);
        }
        // 没变化的字段已经丢掉了, 免得用户确认一条空提议后物品被白白标成已调整
        if (edit.equals(new PatchPackingItemDTO())) {
            throw reject("这次调用没有改变「" + item.getName() + "」的任何字段");
        }
        AssistantProposalVO proposal = new AssistantProposalVO();
        proposal.setType(AssistantProposalType.EDIT);
        proposal.setItemId(itemId);
        proposal.setCurrentName(item.getName());
        proposal.setEdit(edit);
        proposal.setReason(validReason(reason));
        ledger.acceptEdit(itemId);
        return proposal;
    }

    /**
     * 取本轮台账, 服务调模型时放进来的
     */
    private ProposalLedger ledger(InvocationParameters parameters) {
        return parameters.get(ProposalLedger.PARAMETER_KEY);
    }

    /**
     * 提议满了就拒绝, 让模型停止调工具
     */
    private void rejectWhenFull(ProposalLedger ledger) {
        if (ledger.full()) {
            throw reject("本轮提议已达上限 " + ledger.maxProposals() + " 条，请停止调用工具，在回复中告诉用户其余修改下一轮再提");
        }
    }

    /**
     * 去掉首尾空白再校验名称
     */
    private String validName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw reject("物品名称不能为空且不超过 " + MAX_NAME_LENGTH + " 字");
        }
        return trimmed;
    }

    /**
     * 校验数量范围
     */
    private void validQuantity(Integer quantity) {
        if (quantity == null || quantity < 1 || quantity > 99) {
            throw reject("数量须在 1 到 99 之间");
        }
    }

    /**
     * 按本次出行的人群规范化, 不合法时把原因和实际人数一起告诉模型
     */
    private List<ItemAudience> normalizedAudience(List<ItemAudience> audience, PackingPlanVO plan) {
        try {
            return ItemAudience.normalize(audience, plan.getAdultCount(), plan.getChildCount(), plan.getInfantCount(),
                plan.getElderlyCount()).stream().map(ItemAudience::valueOf).toList();
        } catch (IllegalArgumentException error) {
            throw reject(error.getMessage() + "；本次出行：成人 " + plan.getAdultCount() + "、儿童 " + plan.getChildCount()
                + "、婴儿 " + plan.getInfantCount() + "、老人 " + plan.getElderlyCount()
                + "。出行人数变化需要重新生成计划，不能靠修改人群表达");
        }
    }

    /**
     * 校验理由, 超长截断不拒绝: 理由只是展示用, 不值得为几个字多一次模型往返
     */
    private String validReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw reject("请写明提议理由");
        }
        return trimmed.length() > MAX_REASON_LENGTH ? trimmed.substring(0, MAX_REASON_LENGTH) : trimmed;
    }

    /**
     * 构造回传给模型的拒绝原因
     */
    private ToolErrorVisibleToLlmException reject(String message) {
        return ToolErrorVisibleToLlm.from(message);
    }
}
