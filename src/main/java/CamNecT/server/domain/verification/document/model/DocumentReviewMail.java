package CamNecT.server.domain.verification.document.model;

import CamNecT.server.domain.verification.document.dto.AdminReviewDocumentVerificationRequest.Decision;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;

@Entity
@Table(name = "document_review_mail", indexes = @Index(name = "idx_review_mail_due", columnList = "available_at,submission_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentReviewMail {
    @Id
    private Long submissionId;
    @Column(nullable = false, length = 64)
    private String recipientDigest;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 10)
    private Decision decision;
    @Column(nullable = false)
    private int attempts;
    @Column(nullable = false)
    private LocalDateTime availableAt;

    public DocumentReviewMail(long submissionId, String email, Decision decision, LocalDateTime now) {
        this.submissionId = submissionId;
        this.recipientDigest = digest(email);
        this.decision = decision;
        this.availableAt = now;
    }

    public boolean matchesRecipient(String email) {
        return email != null && recipientDigest.equals(digest(email));
    }

    public void claim(LocalDateTime leaseEnd) {
        attempts++;
        availableAt = leaseEnd;
    }

    private static String digest(String email) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(email.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
