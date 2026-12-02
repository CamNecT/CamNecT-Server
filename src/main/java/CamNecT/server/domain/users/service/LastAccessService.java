package CamNecT.server.domain.users.service;

import CamNecT.server.domain.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class LastAccessService {
    private final UserRepository users;

    @Transactional
    public void record(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        users.updateLastAccess(userId, now, now.minusMinutes(5));
    }
}
