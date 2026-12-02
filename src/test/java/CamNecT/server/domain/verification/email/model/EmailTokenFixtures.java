package CamNecT.server.domain.verification.email.model;

import java.time.LocalDateTime;

public class EmailTokenFixtures {
    public static final EmailCodeVerifier VERIFIER = new EmailCodeVerifier("local-test-email-code-key-only");

    public static EmailVerificationToken legacy(String email, String code, long minutes) {
        return legacy(email, code, minutes, LocalDateTime.now());
    }

    public static EmailVerificationToken legacy(String email, String code, long minutes, LocalDateTime now) {
        return EmailVerificationToken.issue(email, null, EmailTokenUtil.sha256Hex(code), minutes, now);
    }
}
