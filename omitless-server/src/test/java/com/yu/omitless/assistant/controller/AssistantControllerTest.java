package com.yu.omitless.assistant.controller;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.assistant.domain.dto.AssistantMessageDTO;
import com.yu.omitless.assistant.domain.vo.AssistantReplyVO;
import com.yu.omitless.assistant.service.AssistantService;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.common.result.Result;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证助手接口的入参校验与转发
 *
 * @author elonlo
 * @since 0.1.0
 */
class AssistantControllerTest {
    /**
     * 助手服务替身
     */
    private final AssistantService assistantService = mock(AssistantService.class);
    /**
     * 被测控制器
     */
    private final AssistantController controller = new AssistantController(assistantService);

    @Test
    void delegatesWithTheCurrentUser() {
        AssistantMessageDTO dto = new AssistantMessageDTO();
        AssistantReplyVO reply = new AssistantReplyVO();
        when(assistantService.chat(1L, 42L, dto)).thenReturn(reply);

        Result<AssistantReplyVO> result = controller.message(42L, dto, new UserPrincipal(1L, "user"));

        assertSame(reply, result.getData());
        verify(assistantService).chat(1L, 42L, dto);
    }

    @Test
    void messageNeedsTextWithin200CharactersAndBothIds() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String ids = "\"requestId\":\"" + UUID.randomUUID() + "\",\"conversationId\":\"" + UUID.randomUUID() + "\"";
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(mapper.readValue("{\"message\":\"不带防晒\"," + ids + "}", AssistantMessageDTO.class)).isEmpty());
            assertTrue(validator.validate(mapper.readValue("{\"message\":\"" + "带".repeat(200) + "\"," + ids + "}",
                    AssistantMessageDTO.class)).isEmpty());
            for (String json : List.of("{" + ids + "}", "{\"message\":\" \"," + ids + "}",
                    "{\"message\":\"" + "带".repeat(201) + "\"," + ids + "}",
                    "{\"message\":\"不带防晒\",\"conversationId\":\"" + UUID.randomUUID() + "\"}",
                    "{\"message\":\"不带防晒\",\"requestId\":\"" + UUID.randomUUID() + "\"}")) {
                assertFalse(validator.validate(mapper.readValue(json, AssistantMessageDTO.class)).isEmpty(), json);
            }
        }
        assertThrows(JsonMappingException.class,
                () -> mapper.readValue("{\"message\":\"不带\",\"requestId\":\"not-a-uuid\"}", AssistantMessageDTO.class));
    }
}
