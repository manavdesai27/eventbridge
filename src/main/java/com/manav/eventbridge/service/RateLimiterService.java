package com.manav.eventbridge.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collections;

@Service
public class RateLimiterService {

    private static final int LIMIT = 100;        // requests per window
    private static final int WINDOW_SECONDS = 60; // window size
    private static final int TTL_SECONDS = WINDOW_SECONDS + 1; // edge safety

    private static final String SCRIPT_SOURCE = "local current = redis.call('INCR', KEYS[1])\n" +
            "if current == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end\n" +
            "return current";

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> script;

    public RateLimiterService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script = RedisScript.of(SCRIPT_SOURCE, Long.class);
    }

    public Result check(String clientId) {
        long now = Instant.now().getEpochSecond();
        long epochMinute = now / 60L;
        String key = key(clientId, epochMinute);

        Long current = redisTemplate.execute(
                script,
                Collections.singletonList(key),
                String.valueOf(TTL_SECONDS)
        );
        long used = current == null ? Long.MAX_VALUE : current;
        boolean allowed = used <= LIMIT;
        long remaining = Math.max(0, LIMIT - used);
        long resetEpoch = (epochMinute + 1) * 60L;

        return new Result(allowed, used, remaining, resetEpoch, LIMIT, WINDOW_SECONDS);
    }

    private static String key(String clientId, long epochMinute) {
        return "ratelimit:" + clientId + ":" + epochMinute;
    }

    public record Result(boolean allowed,
                         long used,
                         long remaining,
                         long resetEpoch,
                         int limit,
                         int windowSeconds) {}
}
