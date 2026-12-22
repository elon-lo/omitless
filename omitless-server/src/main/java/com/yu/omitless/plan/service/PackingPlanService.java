package com.yu.omitless.plan.service;

import com.yu.omitless.common.model.PageResult;
import com.yu.omitless.plan.domain.dto.AddPackingItemDTO;
import com.yu.omitless.plan.domain.dto.ApplyChangesDTO;
import com.yu.omitless.plan.domain.dto.GeneratePlanDTO;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRecommendationDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanSummaryVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;

import java.util.function.BooleanSupplier;

/**
 * 行李计划与清单项管理
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface PackingPlanService {

    /**
     * 校验生成请求的业务约束, 不满足时抛出业务异常
     *
     * @param dto 生成入参
     */
    void validate(GeneratePlanDTO dto);

    /**
     * 保存 Agent 推荐结果, 计划与全部清单项在同一事务内落库, 保存前后都检查取消标记, 已取消则中止落库
     *
     * @param userId         用户 ID
     * @param request        已校验的 Agent 请求
     * @param recommendation Agent 推荐结果
     * @param cancelled      取消标记
     * @return 保存后的计划详情
     */
    PackingPlanVO saveGenerated(Long userId, AgentRequestDTO request, AgentRecommendationDTO recommendation,
                                BooleanSupplier cancelled);

    /**
     * 分页查询用户的行李计划, 按创建时间与主键倒序
     *
     * @param userId   用户 ID
     * @param pageNo   页码, 从 1 开始
     * @param pageSize 每页条数
     * @return 分页结果, 含当页条数与 total
     */
    PageResult<PackingPlanSummaryVO> page(Long userId, long pageNo, long pageSize);

    /**
     * 查询计划详情, 不存在或无权访问时统一返回资源不存在, 防止资源探测
     *
     * @param userId 用户 ID
     * @param planId 计划 ID
     * @return 计划详情, 含全部清单项
     */
    PackingPlanVO get(Long userId, Long planId);

    /**
     * 新增用户来源的清单项
     *
     * @param userId 用户 ID
     * @param planId 计划 ID
     * @param dto    清单项入参
     * @return 新增后的清单项
     */
    PackingItemVO addItem(Long userId, Long planId, AddPackingItemDTO dto);

    /**
     * 部分更新清单项, 名称或分区被修改时来源切换为 USER_EDITED
     *
     * @param userId 用户 ID
     * @param planId 计划 ID
     * @param itemId 清单项 ID
     * @param dto    更新入参, 只处理非空字段
     * @return 更新后的清单项
     */
    PackingItemVO editItem(Long userId, Long planId, Long itemId, PatchPackingItemDTO dto);

    /**
     * 在同一事务中批量新增与修改清单项, 逐条沿用单项接口的规则, 任一条失败整批回滚
     *
     * @param userId 用户 ID
     * @param planId 计划 ID
     * @param dto    新增与修改, 合计 1 至 20 条
     * @return 应用后的计划详情
     */
    PackingPlanVO applyChanges(Long userId, Long planId, ApplyChangesDTO dto);
}
