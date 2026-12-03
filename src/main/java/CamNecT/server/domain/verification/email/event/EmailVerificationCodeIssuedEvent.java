package CamNecT.server.domain.verification.email.event;

import CamNecT.server.domain.verification.email.model.EmailCodeVerifier.Purpose;

public record EmailVerificationCodeIssuedEvent(Long tokenId, int attempt, String email, String code, long expiresMinutes, Purpose purpose) {
    @Override
    public String toString() {
        return "EmailVerificationCodeIssuedEvent[tokenId=" + tokenId + "]";
    }
}
