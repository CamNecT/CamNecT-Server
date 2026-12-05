package CamNecT.server.domain.verification.document.event;

import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.domain.verification.document.dto.AdminReviewDocumentVerificationRequest.Decision;
import CamNecT.server.domain.verification.document.model.*;
import CamNecT.server.domain.verification.document.repository.*;
import CamNecT.server.global.common.config.QuerydslConfig;
import CamNecT.server.global.mail.EmailSender;
import jakarta.mail.internet.InternetAddress;
import jakarta.persistence.EntityManager;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DataJpaTest
@ActiveProfiles("test")
@Import(QuerydslConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DocumentReviewMailDeliveryTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"), ZoneOffset.UTC);
    @Autowired EntityManager entityManager;
    @Autowired DocumentReviewMailRepository queue;
    @Autowired DocumentVerificationSubmissionRepository submissions;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager manager;
    @Autowired JdbcTemplate jdbc;
    final EmailSender sender = mock(EmailSender.class);
    Users owner;
    DocumentVerificationSubmission submission;

    @BeforeEach void setup() {
        queue.deleteAll();
        String name = UUID.randomUUID().toString();
        owner = users.saveAndFlush(Users.builder().username(name).name("Tester").passwordHash("test")
                .email(name + "@example.test").build());
        submission = createSubmission();
        new TransactionTemplate(manager).executeWithoutResult(tx ->
                listener(CLOCK).enqueue(new DocumentVerificationReviewedEvent(submission.getId(), owner.getEmail(), Decision.REJECT)));
    }

    private DocumentVerificationSubmission createSubmission() {
        var now = LocalDateTime.now(CLOCK);
        return submissions.saveAndFlush(DocumentVerificationSubmission.builder().userId(owner.getUserId())
                .docType(DocumentType.ENROLLMENT_CERTIFICATE).status(VerificationStatus.REJECTED)
                .submittedAt(now).uploadedAt(now).storageKey("test").size(1).contentType("image/png")
                .originalFilename("test.png").rejectReason("test reason").build());
    }

    private DocumentVerificationMailListener listener(Clock clock) {
        return new DocumentVerificationMailListener(sender, entityManager, queue, submissions, new TransactionTemplate(manager), clock);
    }

    @Test void retriesAfterRestartAtBoundedIntervalsAndDropsAfterFinalFailure() {
        doThrow(new MailSendException("SMTP unavailable")).when(sender)
                .sendDocumentVerificationResult(anyString(), any(), any(), anyString());
        Clock time = CLOCK;
        for (Duration delay : java.util.List.of(Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(12))) {
            assertThat(listener(time).processOne()).isTrue();
            time = Clock.offset(time, delay);
            assertThat(queue.findById(submission.getId()).orElseThrow().getAvailableAt()).isEqualTo(LocalDateTime.now(time));
            assertThat(listener(Clock.offset(time, Duration.ofSeconds(-1))).processOne()).isFalse();
        }
        assertThat(listener(time).processOne()).isTrue();
        assertThat(listener(time).processOne()).isFalse();
        verify(sender, times(4)).sendDocumentVerificationResult(owner.getEmail(), submission.getDocType(), Decision.REJECT, "test reason");
    }

    @Test void permanentRecipientFailureInsideSpringMailWrapperEndsImmediately() throws Exception {
        var rcpt = new SMTPAddressFailedException(new InternetAddress(owner.getEmail()), "RCPT TO", 550, "recipient rejected");
        var failure = new MailSendException("message rejected", null, Map.of("test", rcpt));
        doThrow(failure).when(sender).sendDocumentVerificationResult(anyString(), any(), any(), anyString());
        assertThat(listener(CLOCK).processOne()).isTrue();
        assertThat(queue.count()).isZero();
        var temporary = new SMTPAddressFailedException(new InternetAddress(owner.getEmail()), "RCPT TO", 450, "temporarily unavailable");
        assertThat(PermanentRecipientFailure.matches(temporary)).isFalse();
    }

    @ParameterizedTest @ValueSource(strings = {"withdrawn", "changed-email", "new-submission", "deleted-submission"})
    void skipsObsoleteMail(String change) {
        switch (change) {
            case "withdrawn" -> jdbc.update("update users set status='WITHDRAWN' where user_id=?", owner.getUserId());
            case "changed-email" -> jdbc.update("update users set email='changed@example.test' where user_id=?", owner.getUserId());
            case "new-submission" -> createSubmission();
            case "deleted-submission" -> submissions.deleteById(submission.getId());
        }
        assertThat(listener(CLOCK).processOne()).isTrue();
        assertThat(queue.count()).isZero();
        verifyNoInteractions(sender);
    }

    @Test void concurrentWorkerCannotSendWhileSmtpIsInFlightAndNoTransactionIsHeld() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(sender).sendDocumentVerificationResult(anyString(), any(), any(), anyString());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> listener(CLOCK).processOne());
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(listener(CLOCK).processOne()).isFalse();
            } finally {
                release.countDown();
            }
            assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(queue.count()).isZero();
    }

    @Test void expiredLeaseIsRecoveredAndOldAttemptCannotFinishOrReschedule() {
        jdbc.update("update document_review_mail set attempts=1, available_at=? where submission_id=?",
                LocalDateTime.now(CLOCK).plusMinutes(10), submission.getId());
        assertThat(listener(CLOCK).processOne()).isFalse();
        doAnswer(call -> {
            assertThat(queue.finish(submission.getId(), 1)).isZero();
            assertThat(queue.retryAt(submission.getId(), 1, LocalDateTime.now(CLOCK))).isZero();
            return null;
        }).when(sender).sendDocumentVerificationResult(anyString(), any(), any(), anyString());
        assertThat(listener(Clock.offset(CLOCK, Duration.ofMinutes(10))).processOne()).isTrue();
        assertThat(queue.count()).isZero();
    }
}
