package CamNecT.server.domain.verification.email.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

@Component
public class EmailCodeVerifier {
    public enum Purpose { SIGNUP, PASSWORD_RESET }

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();

    public EmailCodeVerifier(@Value("${app.auth.email-verification.code-secret:${jwt.secret}}") String secret) {
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public String create(String canonicalEmail, Purpose purpose, String code) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return sign(ENCODE.encodeToString(nonce), canonicalEmail, purpose, code);
    }

    public boolean matches(String stored, String canonicalEmail, Purpose purpose, String code) {
        // Previously issued, short-lived codes use the old 64-character hex representation.
        String expected = stored.length() == 63 && stored.startsWith("v1.") && stored.charAt(19) == '.'
                ? sign(stored.substring(3, 19), canonicalEmail, purpose, code)
                : EmailTokenUtil.sha256Hex(code);
        return MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII), expected.getBytes(StandardCharsets.US_ASCII));
    }

    private String sign(String nonce, String canonicalEmail, Purpose purpose, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            String input = String.join("\u0000", "camnect/email-code/v1", nonce, canonicalEmail, purpose.name(), code);
            return "v1." + nonce + "." + ENCODE.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Email code signing unavailable", e);
        }
    }
}
