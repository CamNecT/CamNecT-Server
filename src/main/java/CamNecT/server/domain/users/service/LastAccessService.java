package CamNecT.server.domain.users.service;

import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.domain.users.model.Users;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.time.Clock;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
public class LastAccessService {
    private final UserRepository users;
    private final Clock clock;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public void recordLogin(Long userId) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), SEOUL);
        users.updateLastAccess(userId, now, now);
    }

    public void record(Users user) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), SEOUL);
        LocalDateTime cutoff = now.minusMinutes(5);
        if (user.getLastAccessAt() == null || user.getLastAccessAt().isBefore(cutoff)) {
            users.updateLastAccess(user.getUserId(), now, cutoff);
        }
    }
}
