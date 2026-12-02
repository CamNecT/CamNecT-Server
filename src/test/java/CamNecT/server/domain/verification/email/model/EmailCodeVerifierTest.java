package CamNecT.server.domain.verification.email.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailCodeVerifierTest {
    @Test
    void bindsNewCodesToIssuanceRecipientAndPurpose() {
        var verifier = EmailTokenFixtures.VERIFIER;
        var purpose = EmailCodeVerifier.Purpose.SIGNUP;
        String stored = verifier.create("a@example.com", purpose, "123456");
        assertThat(stored).hasSize(63).isNotEqualTo(verifier.create("a@example.com", purpose, "123456"));
        assertThat(verifier.matches(stored, "a@example.com", purpose, "123456")).isTrue();
        assertThat(verifier.matches(stored, "b@example.com", purpose, "123456")).isFalse();
        assertThat(verifier.matches(stored, "a@example.com", EmailCodeVerifier.Purpose.PASSWORD_RESET, "123456")).isFalse();
        assertThat(verifier.matches(stored, "a@example.com", purpose, "654321")).isFalse();
    }
}
