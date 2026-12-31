package com.example.api.limit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;

// Token buckets in Redis, shared by every API server (docs/decisions.md, Task 45). A bucket holds perMinute tokens
// and refills evenly: with 10 a minute, one every 6 seconds.
// Redis failing never stops a request: it is let through and logged, as with the answer cache.
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    // Redis runs a script in one step, so requests at the same moment can't take the same token. A bucket is stored
    // as one number, the time it will be full again: taking a token moves that one interval later, and more than a
    // minute ahead means empty. At that time the entry expires by itself. Times are in microseconds by Redis' clock.
    private static final RedisScript<Long> TAKE = RedisScript.of("""
            local minute = 60000000
            local interval = math.floor(minute / tonumber(ARGV[1]))
            local time = redis.call('TIME')
            local now = time[1] * 1000000 + time[2]
            local full = math.max(now, tonumber(redis.call('GET', KEYS[1]) or 0)) + interval
            local wait = full - now - minute
            if wait > 0 then return wait end
            redis.call('SET', KEYS[1], string.format('%.0f', full), 'PX', math.ceil((full - now) / 1000))
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    // Takes one token. Zero: go ahead. Otherwise the time until there is a token again.
    public Duration take(String bucket, int perMinute) {
        try {
            return Duration.of(redis.execute(TAKE, List.of(bucket), String.valueOf(perMinute)), ChronoUnit.MICROS);
        } catch (RuntimeException e) {
            log.warn("Rate limit check failed, letting the request through: {}", e.getClass().getSimpleName());
            return Duration.ZERO;
        }
    }
}
