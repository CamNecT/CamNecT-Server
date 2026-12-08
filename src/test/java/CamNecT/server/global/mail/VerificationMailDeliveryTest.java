package CamNecT.server.global.mail;

import CamNecT.server.domain.verification.document.dto.AdminReviewDocumentVerificationRequest.Decision;
import CamNecT.server.domain.verification.document.model.DocumentType;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Properties;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VerificationMailDeliveryTest {
    private final JavaMailSender primary = mock(JavaMailSender.class);
    private final GmailVerificationBackup backup = mock(GmailVerificationBackup.class);
    private final VerificationMailDelivery route = new VerificationMailDelivery(primary, backup);
    private final MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));

    @BeforeEach
    void prepareMessage() throws Exception {
        message.setFrom("official@example.org");
        message.setRecipients(jakarta.mail.Message.RecipientType.TO, "recipient@example.org");
        message.setSubject("Verification");
        message.setText("123456");
    }

    @Test
    void successfulPrimaryDoesNotUseBackup() throws Exception {
        route.send(message);
        verify(primary).send(message);
        verifyNoInteractions(backup);
    }

    @Test
    void rejectedAuthenticationSendsSameCodeOnceFromBackup() throws Exception {
        doThrow(new MailAuthenticationException("rejected")).when(primary).send(message);
        when(backup.address()).thenReturn("backup@example.org");
        route.send(message);
        verify(backup, times(1)).send(message);
        assertThat(((InternetAddress) message.getFrom()[0]).getAddress()).isEqualTo("backup@example.org");
        assertThat(message.getReplyTo()[0].toString()).isEqualTo("official@example.org");
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo("recipient@example.org");
        assertThat(message.getContent()).isEqualTo("123456");
    }

    @Test
    void connectionSetupFailureFromRealSpringSenderUsesBackup() throws Exception {
        var unavailable = new JavaMailSenderImpl() {
            @Override
            protected Transport connectTransport() throws MessagingException {
                throw new MessagingException("unavailable before SMTP submission");
            }
        };
        when(backup.address()).thenReturn("backup@example.org");
        new VerificationMailDelivery(unavailable, backup).send(message);
        verify(backup).send(message);
    }

    @Test
    void closeFailureAfterRealSubmissionDoesNotUseBackup() throws Exception {
        var transport = mock(Transport.class);
        doThrow(new MessagingException("close failed")).when(transport).close();
        var accepted = new JavaMailSenderImpl() {
            @Override
            protected Transport connectTransport() {
                return transport;
            }
        };
        assertThatThrownBy(() -> new VerificationMailDelivery(accepted, backup).send(message))
                .isInstanceOf(MailSendException.class);
        verify(transport).sendMessage(same(message), any());
        verifyNoInteractions(backup);
    }

    @Test
    void ambiguousSubmissionDoesNotSendTwice() {
        var failure = new MailSendException("connection closed during submission");
        doThrow(failure).when(primary).send(message);
        assertThatThrownBy(() -> route.send(message)).isSameAs(failure);
        verifyNoInteractions(backup);
    }

    @Test
    void bothAccountsRejectedReturnsFailureToExistingRetryQueue() throws Exception {
        doThrow(new MailAuthenticationException("primary")).when(primary).send(message);
        when(backup.address()).thenReturn("backup@example.org");
        var rejected = new MailAuthenticationException("backup");
        doThrow(rejected).when(backup).send(message);
        assertThatThrownBy(() -> route.send(message)).isSameAs(rejected);
        verify(backup).send(message);
    }

    @Test
    void unconfiguredBackupPreservesPrimaryFailure() {
        var failure = new MailAuthenticationException("rejected");
        doThrow(failure).when(primary).send(message);
        assertThatThrownBy(() -> new VerificationMailDelivery(primary, null).send(message)).isSameAs(failure);
    }

    @Test
    void reviewDecisionNeverUsesTheBackupAccount() {
        when(primary.createMimeMessage()).thenReturn(message);
        doThrow(new MailAuthenticationException("rejected")).when(primary).send(message);
        var sender = new SmtpEmailSender(primary, route);
        assertThatThrownBy(() -> sender.sendDocumentVerificationResult("recipient@example.org",
                DocumentType.ENROLLMENT_CERTIFICATE, Decision.APPROVE, null))
                .isInstanceOf(CamNecT.server.global.common.exception.CustomException.class);
        verifyNoInteractions(backup);
    }
}
