package com.yu.omitless.generation.controller;

import com.yu.omitless.city.service.GeoCityService;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.generation.service.GenerationService;
import com.yu.omitless.plan.domain.dto.GeneratePlanDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.service.PackingPlanService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/**
 * 行李计划流式生成接口
 *
 * @author elonlo
 * @since 0.1.0
 */
@RestController
@RequestMapping("/api/plans")
public class GenerationController {
    private static final Logger log = LoggerFactory.getLogger(GenerationController.class);
    /**
     * 请求链路追踪标识头名称
     */
    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    private final PackingPlanService planService;
    private final GenerationService generationService;
    private final GeoCityService cityService;

    public GenerationController(PackingPlanService planService, GenerationService generationService, GeoCityService cityService) {
        this.planService = planService;
        this.generationService = generationService;
        this.cityService = cityService;
    }

    /**
     * 校验生成请求并启动行李计划流式生成, 之后全程使用解析后的请求 ID
     */
    @PostMapping(value = "/generate/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter generate(@RequestHeader(HEADER_REQUEST_ID) String requestId,
                               @Valid @RequestBody GeneratePlanDTO dto,
                               UserPrincipal principal) {
        UUID requestUuid;
        try {
            requestUuid = UUID.fromString(requestId.trim());
        } catch (IllegalArgumentException error) {
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "请求有误，请刷新页面后重试");
        }
        AgentRequestDTO agentRequest = AgentRequestDTO.from(dto, requestUuid);
        log.info("收到生成请求 userId={} transportation={}", principal.getUserId(), agentRequest.getTransportation());
        cityService.resolveCities(agentRequest);
        planService.validate(agentRequest);
        return generationService.generate(principal, agentRequest);
    }
}
