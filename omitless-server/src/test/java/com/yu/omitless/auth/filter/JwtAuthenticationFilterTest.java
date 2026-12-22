package com.yu.omitless.auth.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.auth.jwt.JwtTokenProvider;
import com.yu.omitless.auth.properties.JwtProperties;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 验证认证过滤器的拦截与匿名放行
 *
 * @author elonlo
 * @since 0.1.0
 */
class JwtAuthenticationFilterTest {

    @Test
    void rejectsMissingTokenWithUnauthorizedResponse() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokenProvider, new JwtProperties(), objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/plans");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertEquals(ErrorCodeEnum.USER_UNAUTHORIZED.getCode(), objectMapper.readTree(response.getContentAsString()).get("errorCode").asText());
        verifyNoInteractions(chain, tokenProvider);
    }

    @Test
    void allowsAnonymousCityListWithoutToken() throws Exception {
        JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokenProvider, new JwtProperties(), new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/cities");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        verify(chain).doFilter(request, response);
        verifyNoInteractions(tokenProvider);
    }
}
