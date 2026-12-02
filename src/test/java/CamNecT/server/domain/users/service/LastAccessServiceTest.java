package CamNecT.server.domain.users.service;

import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class LastAccessServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T15:00:00Z"), ZoneOffset.UTC);
    private final LastAccessService service = new LastAccessService(users, clock);

    @Test
    void recordsUnknownOrOldAccessUsingSeoulTime() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 2, 0, 0);
        service.record(Users.builder().userId(1L).build());
        service.record(Users.builder().userId(2L).lastAccessAt(now.minusMinutes(6)).build());
        verify(users).updateLastAccess(1L, now, now.minusMinutes(5));
        verify(users).updateLastAccess(2L, now, now.minusMinutes(5));
    }

    @Test
    void loginRecordsTheCurrentInstantEvenWithinTheActivityInterval() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 2, 0, 0);
        service.recordLogin(1L);
        verify(users).updateLastAccess(1L, now, now);
    }

    @Test
    void doesNotQueryDatabaseForRecentOrFutureAccess() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 2, 0, 0);
        service.record(Users.builder().userId(1L).lastAccessAt(now.minusMinutes(5)).build());
        service.record(Users.builder().userId(2L).lastAccessAt(now.plusMinutes(1)).build());
        verifyNoInteractions(users);
    }
}
