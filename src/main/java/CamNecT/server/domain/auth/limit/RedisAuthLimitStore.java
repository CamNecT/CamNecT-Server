package CamNecT.server.domain.auth.limit;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.auth.token-store", havingValue = "redis", matchIfMissing = true)
class RedisAuthLimitStore implements AuthLimitStore {
    private final StringRedisTemplate redis;

    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            for i, key in ipairs(KEYS) do
                if tonumber(redis.call('GET', key) or '0') >= tonumber(ARGV[i + 1]) then return 0 end
            end
            for _, key in ipairs(KEYS) do
                if redis.call('INCR', key) == 1 then redis.call('EXPIRE', key, ARGV[1]) end
            end
            return 1
            """, Long.class);

    @Override
    public boolean reserve(List<Bucket> buckets, int windowSeconds) {
        List<String> arguments = new ArrayList<>();
        arguments.add(Integer.toString(windowSeconds));
        for (Bucket bucket : buckets) arguments.add(Integer.toString(bucket.capacity()));
        List<String> keys = buckets.stream().map(Bucket::key).toList();
        return Long.valueOf(1).equals(redis.execute(RESERVE, keys, arguments.toArray()));
    }
}
