package com.yu.omitless.generation.controller;

import com.yu.omitless.auth.filter.JwtAuthenticationFilter;
import com.yu.omitless.auth.resolver.UserPrincipalArgumentResolver;
import com.yu.omitless.city.service.GeoCityService;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.handler.GlobalExceptionHandler;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.generation.service.GenerationService;
import com.yu.omitless.plan.domain.dto.CityInfoDTO;
import com.yu.omitless.plan.domain.dto.GeneratePlanDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.enums.Airline;
import com.yu.omitless.plan.enums.Transportation;
import com.yu.omitless.plan.service.PackingPlanService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证生成请求校验与生成服务调用
 *
 * @author elonlo
 * @since 0.1.0
 */
class GenerationControllerTest {
    /**
     * 计划服务替身
     */
    private final PackingPlanService planService = mock(PackingPlanService.class);
    /**
     * 流式生成服务替身
     */
    private final GenerationService generationService = mock(GenerationService.class);
    /**
     * 城市服务替身
     */
    private final GeoCityService cityService = mock(GeoCityService.class);
    /**
     * 被测生成控制器
     */
    private final GenerationController controller = new GenerationController(planService, generationService, cityService);

    @Test
    void rejectsMissingOrInvalidRequestId() {
        UserPrincipal principal = new UserPrincipal(1L, "user");

        BusinessException blank = assertThrows(BusinessException.class, () ->
                controller.generate("  ", request(), principal));
        assertEquals(ErrorCodeEnum.USER_REQUEST_INVALID, blank.getErrorCode());
        assertEquals("请求有误，请刷新页面后重试", blank.getUserTip());

        BusinessException invalid = assertThrows(BusinessException.class, () ->
                controller.generate("not-a-uuid", request(), principal));
        assertEquals(ErrorCodeEnum.USER_REQUEST_INVALID, invalid.getErrorCode());
        assertEquals("请求有误，请刷新页面后重试", invalid.getUserTip());
    }

    @Test
    void successfulRequestPassesTheParsedRequestIdToGenerationService() {
        UUID requestId = UUID.randomUUID();
        UserPrincipal principal = new UserPrincipal(1L, "user");
        SseEmitter emitter = new SseEmitter();
        when(generationService.generate(eq(principal), any())).thenReturn(emitter);

        SseEmitter result = controller.generate(" " + requestId + " ", request(), principal);

        assertNotNull(result);
        verify(cityService).resolveCities(any());
        verify(planService).validate(any());
        ArgumentCaptor<AgentRequestDTO> sent = ArgumentCaptor.forClass(AgentRequestDTO.class);
        verify(generationService).generate(eq(principal), sent.capture());
        assertEquals(requestId, sent.getValue().getRequestId());
    }

    @Test
    void rejectionBeforeStreamingReturnsResultJsonToAnEventStreamClient() throws Exception {
        when(generationService.generate(any(), any()))
                .thenThrow(new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日生成额度已用完，请明天再试"));

        postAsEventStreamClient(5)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.errorCode").value("10002"))
                .andExpect(jsonPath("$.userTip").value("今日生成额度已用完，请明天再试"));
    }

    @Test
    void missingRequestIdHeaderIsRejectedBeforeReachingTheController() throws Exception {
        postAsEventStreamClient(5, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("10001"))
                .andExpect(jsonPath("$.userTip").value("请求有误，请刷新页面后重试"));
        verify(generationService, never()).generate(any(), any());
    }

    @Test
    void invalidBodyReturnsResultJsonToAnEventStreamClient() throws Exception {
        postAsEventStreamClient(31)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.errorCode").value("10001"))
                .andExpect(jsonPath("$.userTip").value("出行天数须为 1–30 天"));
    }

    /**
     * 以浏览器 SSE 客户端的请求头提交生成请求, 经过全局异常处理
     */
    private ResultActions postAsEventStreamClient(int travelDays) throws Exception {
        return postAsEventStreamClient(travelDays, UUID.randomUUID().toString());
    }

    /**
     * 同上, requestId 为 null 时不带请求 ID 头
     */
    private ResultActions postAsEventStreamClient(int travelDays, String requestId) throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new UserPrincipalArgumentResolver())
                .build();
        String body = """
                {"departureCity":{"code":"110000","name":"北京","locationId":"101010100"},
                 "destinationCity":{"code":"460200","name":"三亚","locationId":"101310201"},
                 "tripPurpose":"TOURISM","adultCount":1,"childCount":0,"infantCount":0,"elderlyCount":0,
                 "startDate":"%s","travelDays":%d,"transportation":"AIR"}
                """.formatted(LocalDate.now().plusDays(1), travelDays);
        MockHttpServletRequestBuilder request = post("/api/plans/generate/stream")
                .requestAttr(JwtAuthenticationFilter.PRINCIPAL_ATTRIBUTE, new UserPrincipal(1L, "user"))
                .accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (requestId != null) {
            request.header(GenerationController.HEADER_REQUEST_ID, requestId);
        }
        return mockMvc.perform(request);
    }

    /**
     * 创建有效的行李计划生成请求
     */
    private GeneratePlanDTO request() {
        GeneratePlanDTO request = new GeneratePlanDTO();
        request.setDepartureCity(city("110000", "北京"));
        request.setDestinationCity(city("460200", "三亚"));
        request.setAdultCount(1);
        request.setStartDate(LocalDate.now().plusDays(1));
        request.setTravelDays(5);
        request.setTransportation(Transportation.AIR);
        request.setAirline(Airline.AIR_CHINA);
        return request;
    }

    /**
     * 创建指定编码和名称的城市数据
     */
    private CityInfoDTO city(String code, String name) {
        CityInfoDTO city = new CityInfoDTO();
        city.setCode(code);
        city.setName(name);
        return city;
    }
}
