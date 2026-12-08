package CamNecT.server.global.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.UnsupportedEncodingException;

@Component
@Slf4j
class VerificationMailDelivery {

    private final JavaMailSender primary;
    private final JavaMailSenderImpl fallback;

    @Autowired
    VerificationMailDelivery(JavaMailSender primary, @Value("${spring.mail.username:}") String primaryAddress,
            @Value("${app.auth.email-verification.fallback-username:}") String address,
            @Value("${app.auth.email-verification.fallback-password:}") String password) {
        this(primary, configureFallback(primaryAddress, address, password));
    }

    VerificationMailDelivery(JavaMailSender primary, JavaMailSenderImpl fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    void send(MimeMessage message) throws MessagingException, UnsupportedEncodingException {
        try {
            primary.send(message);
        } catch (MailException failure) {
            if (fallback == null || !failedBeforeSubmission(failure, message)) throw failure;
            log.warn("[mail] Primary SMTP setup failed. Using backup for verification mail. errorType={}",
                    failure.getClass().getSimpleName());
            if (message.getHeader("Reply-To") == null && message.getFrom() != null) {
                message.setReplyTo(message.getFrom());
            }
            message.setFrom(new InternetAddress(fallback.getUsername(), "캠넥트", "UTF-8"));
            fallback.send(message);
        }
    }

    private static boolean failedBeforeSubmission(MailException failure, MimeMessage message) {
        if (failure instanceof MailAuthenticationException) return true;
        // JavaMailSenderImpl records a connectTransport failure as both cause and per-unsent-message error.
        // A submission failure has per-message errors only. A close failure after success has no such entry.
        return failure instanceof MailSendException send && send.getCause() != null
                && send.getFailedMessages().get(message) == send.getCause();
    }

    private static JavaMailSenderImpl configureFallback(String primary, String address, String password) {
        if (!StringUtils.hasText(address) && !StringUtils.hasText(password)) return null;
        if (!StringUtils.hasText(address) || !StringUtils.hasText(password)
                || address.trim().equalsIgnoreCase(primary.trim())) {
            log.warn("[mail] Verification backup disabled. Configure a separate account and its app password.");
            return null;
        }

        var sender = new JavaMailSenderImpl();
        sender.setHost("smtp.gmail.com");
        sender.setPort(587);
        sender.setUsername(address.trim());
        sender.setPassword(password);
        var properties = sender.getJavaMailProperties();
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.starttls.enable", "true");
        properties.setProperty("mail.smtp.starttls.required", "true");
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.connectiontimeout", "5000");
        properties.setProperty("mail.smtp.timeout", "5000");
        properties.setProperty("mail.smtp.writetimeout", "5000");
        return sender;
    }
}
