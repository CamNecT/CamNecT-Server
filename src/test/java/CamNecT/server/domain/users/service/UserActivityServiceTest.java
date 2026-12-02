package CamNecT.server.domain.users.service;

import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.mockito.Mockito.*;

class UserActivityServiceTest {
    @Test
    void usesSeoulMidnightAndSkipsTheRepositoryForTodayOrLater() {
        var users = mock(UserRepository.class);
        var date = LocalDate.of(2026, 11, 30);
        var dayBefore = Users.builder().userId(1L).lastActiveDate(date.minusDays(1)).build();
        var start = Instant.parse("2026-11-29T15:00:00Z");
        new UserActivityService(users, Clock.fixed(start.minusMillis(1), ZoneOffset.UTC)).record(dayBefore);
        var service = new UserActivityService(users, Clock.fixed(start, ZoneOffset.UTC));
        service.record(Users.builder().userId(1L).lastActiveDate(date).build());
        service.record(Users.builder().userId(1L).lastActiveDate(date.plusDays(1)).build());
        verifyNoInteractions(users);
        service.record(dayBefore);
        service.record(Users.builder().userId(2L).build());
        verify(users).advanceLastActiveDate(1L, date);
        verify(users).advanceLastActiveDate(2L, date);
        verifyNoMoreInteractions(users);
    }
}
