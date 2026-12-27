package com.example.sandinify;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class RateLimitFilterTest {

    @Test
    void answersPreflightWithCorsHeadersForFrontendRequests() throws Exception {
        RateLimiterService limiter = mock(RateLimiterService.class);
        RateLimitFilter filter =
                new RateLimitFilter(limiter, 100, 0.5, "http://localhost:5173");
        MockHttpServletRequest request =
                new MockHttpServletRequest("OPTIONS", "/api/playlists");
        request.addHeader("Origin", "http://localhost:5173");
        request.addHeader("Access-Control-Request-Method", "PUT");
        request.addHeader(
                "Access-Control-Request-Headers",
                "authorization,content-type,idempotency-key");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean();

        filter.doFilter(request, response, (req, res) -> chainCalled.set(true));

        assertEquals(HttpServletResponse.SC_NO_CONTENT, response.getStatus());
        assertEquals(
                "http://localhost:5173",
                response.getHeader("Access-Control-Allow-Origin"));
        assertEquals(
                "GET, POST, PUT, DELETE, OPTIONS",
                response.getHeader("Access-Control-Allow-Methods"));
        assertEquals(
                "Authorization, Content-Type, Idempotency-Key",
                response.getHeader("Access-Control-Allow-Headers"));
        assertFalse(chainCalled.get());
        verifyNoInteractions(limiter);
    }
}
