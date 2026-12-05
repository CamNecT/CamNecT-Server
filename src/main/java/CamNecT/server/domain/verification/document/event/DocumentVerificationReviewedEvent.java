package CamNecT.server.domain.verification.document.event;

import CamNecT.server.domain.verification.document.dto.AdminReviewDocumentVerificationRequest;

public record DocumentVerificationReviewedEvent(
        long submissionId, String toEmail, AdminReviewDocumentVerificationRequest.Decision decision
) {}
