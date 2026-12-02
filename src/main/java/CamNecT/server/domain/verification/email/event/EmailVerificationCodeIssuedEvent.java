package CamNecT.server.domain.verification.email.event;

public record EmailVerificationCodeIssuedEvent(Long tokenId, int attempt, String email, String code, long expiresMinutes) {
    @Override
    public String toString() {
        return "EmailVerificationCodeIssuedEvent[tokenId=" + tokenId + "]";
    }
}