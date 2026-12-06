package CamNecT.server.domain.alumni.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.auth.token-store", havingValue = "in-memory")
class InMemoryAlumniVisitStore implements AlumniVisitStore {
    private record Visit(LocalDateTime started, LocalDateTime touched) {}

    private final Clock clock;
    private final Cache<Long, Visit> visits = Caffeine.newBuilder()
            .expireAfterAccess(RETENTION).maximumSize(100_000).build();

    @Override
    public LocalDateTime visitStart(long viewerId, boolean firstPage) {
        return visits.asMap().compute(viewerId, (id, previous) -> {
            LocalDateTime now = LocalDateTime.now(clock);
            if (previous == null || (firstPage && !previous.touched().plus(IDLE).isAfter(now))) {
                return new Visit(now, now);
            }
            return new Visit(previous.started(), now);
        }).started();
    }
}
