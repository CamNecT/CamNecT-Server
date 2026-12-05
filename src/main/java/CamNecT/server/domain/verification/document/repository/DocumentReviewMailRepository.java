package CamNecT.server.domain.verification.document.repository;

import CamNecT.server.domain.verification.document.model.DocumentReviewMail;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

public interface DocumentReviewMailRepository extends JpaRepository<DocumentReviewMail, Long> {
    @Query(value = """
            SELECT * FROM document_review_mail WHERE available_at <= :now
            ORDER BY available_at, submission_id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<DocumentReviewMail> lockNextDue(LocalDateTime now);

    @Transactional
    @Modifying
    @Query("delete from DocumentReviewMail m where m.submissionId = :id and m.attempts = :attempt")
    int finish(long id, int attempt);

    @Transactional
    @Modifying
    @Query("update DocumentReviewMail m set m.availableAt = :due where m.submissionId = :id and m.attempts = :attempt")
    int retryAt(long id, int attempt, LocalDateTime due);
}
