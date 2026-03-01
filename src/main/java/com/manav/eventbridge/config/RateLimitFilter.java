package com.manav.eventbridge.config;

import com.manav.eventbridge.service.RateLimiterService;
import com.manav.eventbridge.metrics.MetricsFacade;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String CLIENT_ID_HEADER = "X-Client-Id";

    private final RateLimiterService rateLimiterService;
    private final MetricsFacade metrics;

    public RateLimitFilter(RateLimiterService rateLimiterService, MetricsFacade metrics) {
        this.rateLimiterService = rateLimiterService;
        this.metrics = metrics;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        // Short-circuit for any non /api/** path before touching Redis
        return uri == null || !uri.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String clientId = request.getHeader(CLIENT_ID_HEADER);
        if (clientId == null || clientId.isBlank()) {
            // Missing client id -> 400 Bad Request
            writeJson(response, HttpServletResponse.SC_BAD_REQUEST,
                    "{\"message\":\"missing X-Client-Id header\"}");
            return;
        }

        RateLimiterService.Result result = rateLimiterService.check(clientId);

        // Always set rate limit headers for /api/** when client id is present
        long now = Instant.now().getEpochSecond();
        response.setHeader("X-RateLimit-Limit", String.valueOf(result.limit()));
        long remaining = Math.max(0, result.remaining());
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));
        response.setHeader("X-RateLimit-Reset", String.valueOf(result.resetEpoch()));

        if (!result.allowed()) {
            long retryAfter = Math.max(0, result.resetEpoch() - now);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            metrics.incrementRateLimitRejection();
            writeJson(response, 429,
                    "{\"message\":\"rate limit exceeded\"}");
            return;
        }

        // log.info("RateLimitFilter triggered for URI={}", request.getRequestURI());

        filterChain.doFilter(request, response);
    }

    private static void writeJson(HttpServletResponse response, int status, String json) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(json);
    }
}
