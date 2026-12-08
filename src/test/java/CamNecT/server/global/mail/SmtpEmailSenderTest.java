package CamNecT.server.global.mail;

import CamNecT.server.domain.verification.email.model.EmailCodeVerifier.Purpose;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SmtpEmailSenderTest {
    @ParameterizedTest
    @CsvSource({"SIGNUP,회원가입", "PASSWORD_RESET,비밀번호 재설정"})
    void identifiesSenderAndPurposeInBothBodies(Purpose purpose, String action) throws Exception {
        var transport = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(transport.createMimeMessage()).thenReturn(message);
        var sender = new SmtpEmailSender(transport, new VerificationMailDelivery(transport, null));
        ReflectionTestUtils.setField(sender, "from", "sender@example.org");

        sender.sendEmailVerificationCode("reader@example.org", "012345", 7, purpose);

        verify(transport).send(message);
        message.saveChanges();
        var from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress()).isEqualTo("sender@example.org");
        assertThat(from.getPersonal()).isEqualTo("캠넥트");
        assertThat(message.getSubject()).isEqualTo("캠넥트 " + action + " 인증번호");
        Map<String, String> bodies = new HashMap<>();
        collectBodies(message, bodies);
        assertThat(bodies).containsOnlyKeys("text/plain", "text/html");
        for (String body : bodies.values()) {
            assertThat(body).contains("캠넥트 " + action + " 화면", "012345", "7분간", "직접 요청하지 않았다면");
        }
    }

    private static void collectBodies(Part part, Map<String, String> bodies) throws Exception {
        if (part.getContent() instanceof Multipart parts) {
            for (int i = 0; i < parts.getCount(); i++) {
                collectBodies(parts.getBodyPart(i), bodies);
            }
        } else {
            bodies.put(part.getContentType().split(";")[0].toLowerCase(java.util.Locale.ROOT), (String) part.getContent());
        }
    }
}
