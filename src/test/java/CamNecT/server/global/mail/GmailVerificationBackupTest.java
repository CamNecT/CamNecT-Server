package CamNecT.server.global.mail;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.Properties;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GmailVerificationBackupTest {
    private final RestClient.Builder client = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(client).build();
    private final GmailVerificationBackup sender = new GmailVerificationBackup("backup@example.org",
            "test-client", "test-secret", "refresh-test", client.build());
    private final Session session = Session.getInstance(new Properties());

    private MimeMessage message() throws Exception {
        var message = new MimeMessage(session);
        message.setFrom("backup@example.org");
        message.setRecipients(jakarta.mail.Message.RecipientType.TO,"recipient@example.org");
        message.setSubject("인증");
        message.setText("012345", "UTF-8");
        return message;
    }

    private void token(String scope) {
        server.expect(requestTo("https://oauth2.googleapis.com/token")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {"access_token":"test-token","scope":"%s","expires_in":3600}
                        """.formatted(scope), MediaType.APPLICATION_JSON));
    }

    @Test
    void sendsExistingMimeWithSendOnlyTokenAndReusesToken() throws Exception {
        token(GmailVerificationBackup.SEND_SCOPE);
        server.expect(org.springframework.test.web.client.ExpectedCount.twice(),
                        requestTo("https://gmail.googleapis.com/gmail/v1/users/backup%40example.org/messages/send"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(request -> {
                    var body = ((MockClientHttpRequest) request).getBodyAsBytes();
                    var raw = new ObjectMapper().readTree(body).get("raw").asText();
                    try {
                        var mime = new MimeMessage(session, new ByteArrayInputStream(Base64.getUrlDecoder().decode(raw)));
                        assertThat(mime.getContent()).isEqualTo("012345");
                        assertThat(mime.getSubject()).isEqualTo("인증");
                    } catch (jakarta.mail.MessagingException e) {
                        throw new AssertionError(e);
                    }
                }).andRespond(withSuccess("{\"id\":\"accepted\"}", MediaType.APPLICATION_JSON));
        sender.send(message());
        sender.send(message());
        server.verify();
    }

    @Test
    void rejectsTokenWithMailboxReadAccessBeforeSending() {
        token(GmailVerificationBackup.SEND_SCOPE + " https://www.googleapis.com/auth/gmail.readonly");
        assertThatThrownBy(() -> sender.send(message())).isInstanceOf(MailSendException.class);
        server.verify();
    }

    @Test
    void definitiveAuthorizationRejectionForcesRefreshOnTheNextDelivery() throws Exception {
        String endpoint = "https://gmail.googleapis.com/gmail/v1/users/backup%40example.org/messages/send";
        token(GmailVerificationBackup.SEND_SCOPE);
        server.expect(requestTo(endpoint)).andRespond(withUnauthorizedRequest());
        token(GmailVerificationBackup.SEND_SCOPE);
        server.expect(requestTo(endpoint)).andRespond(withSuccess());
        assertThatThrownBy(() -> sender.send(message())).isInstanceOf(MailSendException.class);
        sender.send(message());
        server.verify();
    }

    @Test
    void rejectedRefreshDoesNotSubmitMailOrExposeProviderBody() {
        server.expect(requestTo("https://oauth2.googleapis.com/token")).andRespond(withBadRequest().body("private response"));
        assertThatThrownBy(() -> sender.send(message())).isInstanceOf(MailSendException.class)
                .hasMessageNotContaining("private response");
        server.verify();
    }
}
