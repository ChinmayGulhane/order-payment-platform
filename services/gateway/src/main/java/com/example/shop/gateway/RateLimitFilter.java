package com.example.shop.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

/** Limits each user, or each address before login. Nginx separately limits logins and floods. */
class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimiter limiter;
    private final int limit;

    RateLimitFilter(RateLimiter limiter, int limit) {
        this.limiter = limiter;
        this.limit = limit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isOverLimit(request)) {
            response.setHeader("Retry-After", "60");
            response.sendError(HttpStatus.TOO_MANY_REQUESTS.value());
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isOverLimit(HttpServletRequest request) {
        var user = request.getUserPrincipal();
        try {
            return limiter.count(user != null ? "user:" + user.getName() : "ip:" + request.getRemoteAddr()) > limit;
        } catch (DataAccessException e) {
            // Public pages should survive a Redis outage, so an uncounted request is let through.
            log.warn("Rate limit skipped: {}", e.toString());
            return false;
        }
    }
}
