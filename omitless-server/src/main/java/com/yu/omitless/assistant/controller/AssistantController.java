package com.yu.omitless.assistant.controller;

import com.yu.omitless.assistant.domain.dto.AssistantMessageDTO;
import com.yu.omitless.assistant.domain.vo.AssistantReplyVO;
import com.yu.omitless.assistant.service.AssistantService;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.common.result.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 清单助手接口
 *
 * @author elonlo
 * @since 0.1.0
 */
@RestController
@RequestMapping("/api/plans")
public class AssistantController {

    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    /**
     * 给助手发一条消息, 同步返回回复和待确认的提议
     */
    @PostMapping("/{planId}/assistant/messages")
    public Result<AssistantReplyVO> message(@PathVariable Long planId, @Valid @RequestBody AssistantMessageDTO dto,
                                            UserPrincipal principal) {
        return Result.success(assistantService.chat(principal.getUserId(), planId, dto));
    }
}
