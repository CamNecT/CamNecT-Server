package CamNecT.server.global.mail;

import CamNecT.server.domain.verification.document.dto.AdminReviewDocumentVerificationRequest;
import CamNecT.server.domain.verification.document.model.DocumentType;
import CamNecT.server.domain.verification.email.model.EmailCodeVerifier.Purpose;

public interface EmailSender {
    void sendEmailVerificationCode(String toEmail, String code, long expiresMinutes, Purpose purpose);

    void sendDocumentVerificationResult(String toEmail,
                                        DocumentType docType,
                                        AdminReviewDocumentVerificationRequest.Decision decision,
                                        String reason);
}
