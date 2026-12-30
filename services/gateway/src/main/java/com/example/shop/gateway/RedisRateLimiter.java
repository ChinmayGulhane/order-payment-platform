package com.example.shop.gateway;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Counts in Redis, so the limit holds across all gateway instances. */
@Component
class RedisRateLimiter implements RateLimiter {

    /** One script, so a crash cannot leave a counter without an expiry. */
    private static final RedisScript<Long> SCRIPT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], 60) end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;

    RedisRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public long count(String caller) {
        return redis.execute(SCRIPT, List.of("rate:" + caller));
    }
}
