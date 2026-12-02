package CamNecT.server.domain.auth.service;

import CamNecT.server.domain.auth.dto.account.FindUsernameRequest;
import CamNecT.server.domain.auth.dto.account.FindUsernameResponse;
import CamNecT.server.domain.auth.model.UsernameRecoveryMail;
import CamNecT.server.domain.auth.repository.UsernameRecoveryMailRepository;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AccountRecoveryService {
    private final UserRepository users;
    private final UsernameRecoveryMailRepository mail;
    private final Clock clock;

    @Transactional
    public FindUsernameResponse findUsername(FindUsernameRequest req) {
        String email = req.email() == null ? "" : req.email().trim();
        String name = req.name() == null ? "" : req.name().trim();
        if (!email.isEmpty() && email.length() <= 255 && !name.isEmpty() && name.length() <= 100) {
            users.findUserIdByEmail(email).flatMap(users::findByIdForUpdate)
                    .filter(user -> user.getStatus() != UserStatus.WITHDRAWN && name.equals(user.getName())
                            && email.equalsIgnoreCase(user.getEmail()))
                    .ifPresent(user -> {
                        var now = LocalDateTime.now(clock);
                        var entry = mail.findLocked(user.getUserId())
                                .orElseGet(() -> new UsernameRecoveryMail(user.getUserId()));
                        if (entry.request(user.getEmail(), now)) mail.save(entry);
                    });
        }
        return new FindUsernameResponse(true);
    }
}
