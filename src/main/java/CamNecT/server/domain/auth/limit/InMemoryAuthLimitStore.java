package CamNecT.server.domain.auth.limit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.auth.token-store", havingValue = "in-memory")
class InMemoryAuthLimitStore implements AuthLimitStore {
    private record Counter(long expiresAt, int used) {}
    private final Clock clock;
    private final Cache<String, Counter> counters = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10)).maximumSize(100_000).build();

    @Override
    public synchronized boolean reserve(List<Bucket> buckets, int windowSeconds) {
        long now = clock.instant().getEpochSecond();
        for (Bucket bucket : buckets) {
            Counter current = counters.getIfPresent(bucket.key());
            if (current != null && current.expiresAt() > now && current.used() >= bucket.capacity()) return false;
        }
        for (Bucket bucket : buckets) {
            Counter current = counters.getIfPresent(bucket.key());
            Counter next = current == null || current.expiresAt() <= now
                    ? new Counter(now + windowSeconds, 1) : new Counter(current.expiresAt(), current.used() + 1);
            counters.put(bucket.key(), next);
        }
        return true;
    }
}
