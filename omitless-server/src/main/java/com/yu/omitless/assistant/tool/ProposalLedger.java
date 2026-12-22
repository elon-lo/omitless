package com.yu.omitless.assistant.tool;

import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * 清单助手单轮对话的提议台账
 *
 * @author elonlo
 * @since 0.1.0
 */
public class ProposalLedger {

    /**
     * 台账在 InvocationParameters 中的键
     */
    public static final String PARAMETER_KEY = "proposalLedger";

    /**
     * 本轮开始时读的计划, 归属已校验过
     */
    private final PackingPlanVO plan;

    /**
     * 本轮提议条数上限
     */
    private final int maxProposals;

    /**
     * 本轮已采纳修改提议的清单项 ID
     */
    private final Set<String> editedItemIds = new HashSet<>();

    /**
     * 本轮已采纳新增提议的物品名称
     */
    private final Set<String> addedNames = new HashSet<>();

    public ProposalLedger(PackingPlanVO plan, int maxProposals) {
        this.plan = plan;
        this.maxProposals = maxProposals;
    }

    /**
     * 本轮开始时读的计划
     */
    public PackingPlanVO plan() {
        return plan;
    }

    /**
     * 本轮提议条数上限
     */
    public int maxProposals() {
        return maxProposals;
    }

    /**
     * 本轮提议是否已满
     */
    public boolean full() {
        return editedItemIds.size() + addedNames.size() >= maxProposals;
    }

    /**
     * 按 ID 查找计划中的清单项
     */
    public Optional<PackingItemVO> findItem(String itemId) {
        return plan.getItems().stream().filter(item -> item.getId().equals(itemId)).findFirst();
    }

    /**
     * 本轮是否已采纳过对该清单项的修改
     */
    public boolean edited(String itemId) {
        return editedItemIds.contains(itemId);
    }

    /**
     * 本轮是否已采纳过同名物品的新增
     */
    public boolean added(String name) {
        return addedNames.contains(name);
    }

    /**
     * 记一条采纳的新增; 被拒的不记, 模型改正后还能再提同一件
     */
    public void acceptAdd(String name) {
        addedNames.add(name);
    }

    /**
     * 记一条采纳的修改; 被拒的不记, 模型改正后还能再提同一件
     */
    public void acceptEdit(String itemId) {
        editedItemIds.add(itemId);
    }
}
