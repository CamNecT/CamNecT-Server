package CamNecT.server.domain.auth.service;

import CamNecT.server.domain.auth.repository.UsernameRecoveryMailRepository;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class UsernameRecoveryDelivery {
    private final UserRepository users;
    private final UsernameRecoveryMailRepository queue;
    private final TransactionTemplate transactions;
    private final JavaMailSender sender;
    private final Clock clock;
    @Value("${spring.mail.username:}") private String from;

    private record Delivery(String lease, String email, String username) {}

    @Scheduled(initialDelayString = "${app.auth.username-recovery.initial-delay-ms:5000}", fixedDelayString = "${app.auth.username-recovery.poll-ms:5000}")
    public void dispatch() {
        for (var id : queue.due(LocalDateTime.now(clock), PageRequest.of(0, 5))) {
            Delivery target = transactions.execute(status -> claim(id));
            if (target == null) continue;
            try {
                var message = new SimpleMailMessage();
                if (from != null && !from.isBlank()) message.setFrom(from);
                message.setTo(target.email());
                message.setSubject("CamNecT 아이디 찾기 안내");
                message.setText("가입하신 CamNecT 아이디는 " + target.username() + " 입니다.");
                sender.send(message);
            } catch (org.springframework.mail.MailException ex) {
                log.warn("Username recovery mail delivery will be retried");
                continue;
            }
            transactions.executeWithoutResult(status -> queue.findLocked(id)
                    .filter(row -> target.lease().equals(row.getClaim())).ifPresent(row -> row.complete()));
        }
    }

    private Delivery claim(Long id) {
        var now = LocalDateTime.now(clock);
        var user = users.findByIdForUpdate(id).orElse(null);
        var row = queue.findLocked(id).orElse(null);
        if (row == null || row.getNextAttemptAt().isAfter(now)) return null;
        if (row.expired(now) || row.isDelivered() || user == null || user.getStatus() == UserStatus.WITHDRAWN
                || !row.matches(user.getEmail())) {
            queue.delete(row);
            return null;
        }
        return new Delivery(row.lease(now), user.getEmail(), user.getUsername());
    }
}
