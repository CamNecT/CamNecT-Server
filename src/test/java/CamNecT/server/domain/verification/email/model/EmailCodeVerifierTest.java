package CamNecT.server.domain.verification.email.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailCodeVerifierTest {
    @Test
    void bindsNewCodesToIssuanceRecipientAndPurpose() {
        var verifier = EmailTokenFixtures.VERIFIER;
        var purpose = EmailCodeVerifier.Purpose.SIGNUP;
        String stored = verifier.issue("a@example.com", purpose);
        String code = verifier.deliveryCode(stored, "a@example.com", purpose);
        assertThat(stored).hasSize(63).isNotEqualTo(verifier.issue("a@example.com", purpose));
        assertThat(verifier.matches(stored, "a@example.com", purpose, code)).isTrue();
        assertThat(verifier.matches(stored, "b@example.com", purpose, code)).isFalse();
        assertThat(verifier.matches(stored, "a@example.com", EmailCodeVerifier.Purpose.PASSWORD_RESET, code)).isFalse();
        assertThat(verifier.matches(stored, "a@example.com", purpose, code + "0")).isFalse();
    }
}
