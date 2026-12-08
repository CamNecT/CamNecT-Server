package CamNecT.server.global.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.MailSendException;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

class GmailVerificationBackup {

    static final String SEND_SCOPE = "https://www.googleapis.com/auth/gmail.send";
    private final String address;
    private final String clientId;
    private final String clientSecret;
    private final String refreshToken;
    private final RestClient http;
    private String accessToken;
    private Instant refreshAt = Instant.MIN;

    GmailVerificationBackup(String address, String clientId, String clientSecret, String refreshToken,
                            RestClient http) {
        this.address = address;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.refreshToken = refreshToken;
        this.http = http;
    }

    static RestClient httpClient() {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(5000);
        requests.setReadTimeout(5000);
        return RestClient.builder().requestFactory(requests).build();
    }

    String address() {
        return address;
    }

    void send(MimeMessage message) throws MessagingException {
        var bytes = new ByteArrayOutputStream();
        try {
            message.saveChanges();
            message.writeTo(bytes);
            String token = token();
            var result = http.post().uri("https://gmail.googleapis.com/gmail/v1/users/{sender}/messages/send", address)
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("raw", Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())))
                    .retrieve().toBodilessEntity();
            if (!result.getStatusCode().is2xxSuccessful()) throw new MailSendException("Backup Gmail did not accept the message");
        } catch (HttpClientErrorException.Unauthorized e) {
            synchronized (this) { refreshAt = Instant.MIN; }
            throw new MailSendException("Backup Gmail authorization rejected");
        } catch (IOException | RestClientException e) {
            // Error bodies can include message details. Keep them out of logs and API responses.
            throw new MailSendException("Backup Gmail submission failed");
        }
    }

    private synchronized String token() {
        if (Instant.now().isBefore(refreshAt)) return accessToken;
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        form.add("grant_type", "refresh_token");
        var response = http.post().uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().body(TokenResponse.class);
        if (response == null || response.access_token() == null || response.access_token().isBlank()
                || !SEND_SCOPE.equals(response.scope()) || response.expires_in() <= 0) {
            throw new MailSendException("Expected a send-only Gmail access token");
        }
        accessToken = response.access_token();
        refreshAt = Instant.now().plusSeconds(Math.max(0, response.expires_in() - 60));
        return accessToken;
    }

    private record TokenResponse(String access_token, String scope, long expires_in) {}
}
