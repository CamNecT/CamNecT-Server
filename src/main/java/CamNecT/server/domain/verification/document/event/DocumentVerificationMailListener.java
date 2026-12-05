package CamNecT.server.domain.verification.document.event;

import CamNecT.server.domain.verification.document.dto.AdminReviewDocumentVerificationRequest.Decision;
import CamNecT.server.domain.verification.document.model.DocumentReviewMail;
import CamNecT.server.domain.verification.document.model.VerificationStatus;
import CamNecT.server.domain.verification.document.repository.DocumentReviewMailRepository;
import CamNecT.server.domain.verification.document.repository.DocumentVerificationSubmissionRepository;
import CamNecT.server.global.mail.EmailSender;
import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentVerificationMailListener {
    private static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(12));
    private final EmailSender sender;
    private final EntityManager entityManager;
    private final DocumentReviewMailRepository queue;
    private final DocumentVerificationSubmissionRepository submissions;
    private final TransactionTemplate transaction;
    private final Clock clock;
    // One active drain and one queued wake-up cover concurrent commits and the idle transition.
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofPlatform().name("review-mail-", 0).factory(),
            new ThreadPoolExecutor.DiscardPolicy());

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void enqueue(DocumentVerificationReviewedEvent event) {
        if (StringUtils.hasText(event.toEmail())) {
            entityManager.persist(new DocumentReviewMail(event.submissionId(), event.toEmail(),
                    event.decision(), LocalDateTime.now(clock)));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterReview(DocumentVerificationReviewedEvent event) {
        wake();
    }

    @Scheduled(fixedDelayString = "${app.verification.document.mail-recovery-ms:1800000}")
    public void wake() {
        worker.execute(() -> {
            try {
                for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) {
                    if (!processOne()) break;
                }
            } catch (RuntimeException ex) {
                log.warn("Review mail queue unavailable: {}", ex.getClass().getSimpleName());
            }
        });
    }

    boolean processOne() {
        DocumentReviewMail mail = transaction.execute(tx -> {
            LocalDateTime now = LocalDateTime.now(clock);
            return queue.lockNextDue(now).map(row -> {
                row.claim(now.plusMinutes(10));
                return row;
            }).orElse(null);
        });
        if (mail == null) return false;
        long id = mail.getSubmissionId();
        int attempt = mail.getAttempts();
        if (attempt > RETRY_DELAYS.size() + 1) {
            log.warn("Review mail attempts exhausted after interrupted delivery: submissionId={}", id);
            queue.finish(id, attempt);
            return true;
        }
        var expected = mail.getDecision() == Decision.APPROVE ? VerificationStatus.APPROVED : VerificationStatus.REJECTED;
        var content = submissions.findCurrentReviewMail(id, expected).filter(c -> mail.matchesRecipient(c.getEmail()));
        try {
            content.ifPresent(c -> sender.sendDocumentVerificationResult(c.getEmail(), c.getDocType(),
                    mail.getDecision(), c.getReason()));
        } catch (RuntimeException ex) {
            if (attempt <= RETRY_DELAYS.size() && !PermanentRecipientFailure.matches(ex)) {
                queue.retryAt(id, attempt, LocalDateTime.now(clock).plus(RETRY_DELAYS.get(attempt - 1)));
                return true;
            }
            log.warn("Review mail stopped: submissionId={} attempt={} errorType={}",
                    id, attempt, ex.getClass().getSimpleName());
        }
        queue.finish(id, attempt);
        return true;
    }

    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }
}
