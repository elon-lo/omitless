package com.yu.omitless.common.handler;

import com.yu.omitless.auth.filter.JwtAuthenticationFilter;
import com.yu.omitless.auth.resolver.UserPrincipalArgumentResolver;
import com.yu.omitless.common.model.UserPrincipal;
import com.yu.omitless.plan.controller.PackingPlanController;
import com.yu.omitless.plan.service.PackingPlanService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证全局异常处理
 *
 * @author elonlo
 * @since 0.1.0
 */
class GlobalExceptionHandlerTest {
    /**
     * 计划服务替身
     */
    private final PackingPlanService planService = mock(PackingPlanService.class);
    /**
     * 挂载计划接口与全局异常处理的 MockMvc
     */
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new PackingPlanController(planService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .setCustomArgumentResolvers(new UserPrincipalArgumentResolver())
            .build();

    @Test
    void malformedJsonBodyReturns400() throws Exception {
        mockMvc.perform(signedIn(post("/api/plans/1/items")).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("10001"))
                .andExpect(jsonPath("$.userTip").value("请求有误，请刷新页面后重试"));
    }

    @Test
    void unknownEnumValueReturns400() throws Exception {
        mockMvc.perform(signedIn(post("/api/plans/1/items/2")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"section\":\"KITCHEN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("10001"));
    }

    @Test
    void pathVariableTypeMismatchReturns400() throws Exception {
        mockMvc.perform(signedIn(get("/api/plans/not-a-number")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("10001"));
    }

    @Test
    void unknownPathReturns404() throws Exception {
        mockMvc.perform(signedIn(get("/api/no-such-path")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("10005"))
                .andExpect(jsonPath("$.userTip").value("内容不存在或已被删除"));
    }

    @Test
    void unsupportedMethodReturns405WithAllowHeader() throws Exception {
        mockMvc.perform(signedIn(delete("/api/plans")))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"))
                .andExpect(jsonPath("$.errorCode").value("10001"));
    }

    @Test
    void unsupportedContentTypeReturns415() throws Exception {
        mockMvc.perform(signedIn(post("/api/plans/1/items")).contentType(MediaType.TEXT_PLAIN).content("雨伞"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.errorCode").value("10001"));
    }

    @Test
    void unknownExceptionReturns500WithoutLeakingItsMessage() throws Exception {
        when(planService.get(1L, 42L)).thenThrow(new IllegalStateException("SECRET_INTERNAL_DETAIL"));

        mockMvc.perform(signedIn(get("/api/plans/42")))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("500"))
                .andExpect(jsonPath("$.userTip").value("系统繁忙，请稍后重试"))
                .andExpect(content().string(not(containsString("SECRET_INTERNAL_DETAIL"))));
    }

    /**
     * 模拟认证过滤器已写入当前用户
     */
    private MockHttpServletRequestBuilder signedIn(MockHttpServletRequestBuilder request) {
        return request.requestAttr(JwtAuthenticationFilter.PRINCIPAL_ATTRIBUTE, new UserPrincipal(1L, "user"));
    }
}
