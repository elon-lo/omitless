package com.yu.omitless.common.filter;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证请求 ID 进出 MDC 与非法请求头的替换
 *
 * @author elonlo
 * @since 0.1.0
 */
class RequestIdFilterTest {
    /**
     * 被测过滤器
     */
    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void putsHeaderIntoMdcDuringRequestAndClearsAfter() throws Exception {
        String requestId = UUID.randomUUID().toString();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER_REQUEST_ID, requestId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seen.set(MDC.get(RequestIdFilter.MDC_REQUEST_ID)));

        assertEquals(requestId, seen.get());
        assertEquals(requestId, response.getHeader(RequestIdFilter.HEADER_REQUEST_ID));
        assertNull(MDC.get(RequestIdFilter.MDC_REQUEST_ID));
    }

    @Test
    void replacesHeaderThatIsNotUuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER_REQUEST_ID, "x\n伪造的日志行");
        AtomicReference<String> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(MDC.get(RequestIdFilter.MDC_REQUEST_ID)));

        assertDoesNotThrow(() -> UUID.fromString(seen.get()));
    }
}
