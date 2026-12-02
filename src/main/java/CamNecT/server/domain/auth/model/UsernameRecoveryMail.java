package CamNecT.server.domain.auth.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Entity
@Table(name = "username_recovery_mail", indexes = @Index(name = "ix_recovery_due", columnList = "next_attempt_at,user_id"))
@Getter
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class UsernameRecoveryMail {
    @Id @Column(name = "user_id") private Long userId;
    @Column(nullable = false, length = 64) private String emailFingerprint;
    @Column(nullable = false) private LocalDateTime requestedAt;
    @Column(nullable = false) private LocalDateTime nextAttemptAt;
    @Column(length = 36) private String claim;
    private boolean delivered;

    public UsernameRecoveryMail(Long userId) { this.userId = userId; }

    public boolean request(String address, LocalDateTime now) {
        if (requestedAt != null && !expired(now) && (!delivered || requestedAt.plusMinutes(1).isAfter(now))) {
            return false;
        }
        emailFingerprint = fingerprint(address);
        requestedAt = now;
        nextAttemptAt = now;
        delivered = false;
        claim = null;
        return true;
    }

    public boolean expired(LocalDateTime now) { return !requestedAt.plusMinutes(15).isAfter(now); }

    public boolean matches(String email) { return email != null && emailFingerprint.equals(fingerprint(email)); }

    public String lease(LocalDateTime now) {
        nextAttemptAt = now.plusMinutes(2);
        claim = UUID.randomUUID().toString();
        return claim;
    }

    public void complete() {
        delivered = true;
        nextAttemptAt = requestedAt.plusMinutes(15);
        claim = null;
    }

    private static String fingerprint(String email) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(email.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
