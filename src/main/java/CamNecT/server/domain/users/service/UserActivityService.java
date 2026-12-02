package CamNecT.server.domain.users.service;

import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserActivityService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final UserRepository users;
    private final Clock clock;

    public void record(Users authenticatedUser) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        LocalDate recorded = authenticatedUser.getLastActiveDate();
        if (recorded == null || recorded.isBefore(today)) {
            users.advanceLastActiveDate(authenticatedUser.getUserId(), today);
        }
    }
}
