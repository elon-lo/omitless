package com.yu.omitless.plan.controller;

import com.yu.omitless.common.domain.dto.PageQueryDTO;
import com.yu.omitless.common.model.PageResult;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.common.result.Result;
import com.yu.omitless.plan.domain.dto.AddPackingItemDTO;
import com.yu.omitless.plan.domain.dto.ApplyChangesDTO;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanSummaryVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.service.PackingPlanService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 行李计划与清单项接口
 *
 * @author elonlo
 * @since 0.1.0
 */
@RestController
@RequestMapping("/api/plans")
public class PackingPlanController {

    private final PackingPlanService planService;

    public PackingPlanController(PackingPlanService planService) {
        this.planService = planService;
    }

    /**
     * 分页查询当前用户的计划
     */
    @GetMapping
    public Result<PageResult<PackingPlanSummaryVO>> list(@Valid PageQueryDTO query, UserPrincipal principal) {
        return Result.success(planService.page(principal.getUserId(), query.getPageNo(), query.getPageSize()));
    }

    /**
     * 查询计划详情
     */
    @GetMapping("/{planId}")
    public Result<PackingPlanVO> get(@PathVariable Long planId, UserPrincipal principal) {
        return Result.success(planService.get(principal.getUserId(), planId));
    }

    /**
     * 新增清单项(来源记为 USER)
     */
    @PostMapping("/{planId}/items")
    public Result<PackingItemVO> addItem(@PathVariable Long planId, @Valid @RequestBody AddPackingItemDTO dto, UserPrincipal principal) {
        return Result.success(planService.addItem(principal.getUserId(), planId, dto));
    }

    /**
     * 更新单个清单项的部分字段
     */
    @PostMapping("/{planId}/items/{itemId}")
    public Result<PackingItemVO> editItem(@PathVariable Long planId, @PathVariable Long itemId,
                                          @Valid @RequestBody PatchPackingItemDTO dto, UserPrincipal principal) {
        return Result.success(planService.editItem(principal.getUserId(), planId, itemId, dto));
    }

    /**
     * 批量应用清单修改, 全部成功或全部回滚, 返回应用后的计划详情
     */
    @PostMapping("/{planId}/items/batch")
    public Result<PackingPlanVO> applyChanges(@PathVariable Long planId, @Valid @RequestBody ApplyChangesDTO dto,
                                              UserPrincipal principal) {
        return Result.success(planService.applyChanges(principal.getUserId(), planId, dto));
    }
}
