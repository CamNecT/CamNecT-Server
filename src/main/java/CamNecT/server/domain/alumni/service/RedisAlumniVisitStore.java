package CamNecT.server.domain.alumni.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Component
@ConditionalOnProperty(name = "app.auth.token-store", havingValue = "redis", matchIfMissing = true)
class RedisAlumniVisitStore implements AlumniVisitStore {
    // The remaining TTL also tells us how long the viewer has been idle.
    private static final DefaultRedisScript<String> TOUCH = new DefaultRedisScript<>("""
            local started = redis.call('GET', KEYS[1])
            if not started or (ARGV[2] == '1' and redis.call('PTTL', KEYS[1]) <= tonumber(ARGV[4])) then
                started = ARGV[1]
            end
            redis.call('SET', KEYS[1], started, 'PX', ARGV[3])
            return started
            """, String.class);

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final String prefix;

    RedisAlumniVisitStore(StringRedisTemplate redis, Clock clock,
                          @Value("${app.auth.redis.key-prefix}") String keyPrefix) {
        this.redis = redis;
        this.clock = clock;
        this.prefix = keyPrefix + "alumni:visit:";
    }

    @Override
    public LocalDateTime visitStart(long viewerId, boolean firstPage) {
        String started = redis.execute(TOUCH, List.of(prefix + viewerId),
                LocalDateTime.now(clock).toString(), firstPage ? "1" : "0",
                Long.toString(RETENTION.toMillis()), Long.toString(RETENTION.minus(IDLE).toMillis()));
        return LocalDateTime.parse(started);
    }
}
