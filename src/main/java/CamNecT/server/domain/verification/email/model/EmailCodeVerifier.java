package CamNecT.server.domain.verification.email.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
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

    public String issue(String canonicalEmail, Purpose purpose) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        String id = ENCODE.encodeToString(nonce);
        return sign(id, canonicalEmail, purpose, deriveCode(id, canonicalEmail, purpose));
    }

    public boolean canDeliver(String verifier, String canonicalEmail, Purpose purpose) {
        return verifier.startsWith("v1.") && verifier.length() == 63
                && matches(verifier, canonicalEmail, purpose, deriveCode(verifier.substring(3, 19), canonicalEmail, purpose));
    }

    public String deliveryCode(String verifier, String canonicalEmail, Purpose purpose) {
        String code = deriveCode(verifier.substring(3, 19), canonicalEmail, purpose);
        if (!matches(verifier, canonicalEmail, purpose, code)) {
            throw new IllegalStateException("Verification delivery key mismatch");
        }
        return code;
    }

    private String deriveCode(String id, String email, Purpose purpose) {
        byte[] digest = hmac(String.join("\u0000", "camnect/email-delivery/v1", id, email, purpose.name()));
        long number = Integer.toUnsignedLong(ByteBuffer.wrap(digest).getInt());
        return String.format(Locale.ROOT, "%06d", number % 1_000_000);
    }

    public boolean matches(String stored, String canonicalEmail, Purpose purpose, String code) {
        // Previously issued, short-lived codes use the old 64-character hex representation.
        String expected = stored.length() == 63 && stored.startsWith("v1.") && stored.charAt(19) == '.'
                ? sign(stored.substring(3, 19), canonicalEmail, purpose, code)
                : EmailTokenUtil.sha256Hex(code);
        return MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII), expected.getBytes(StandardCharsets.US_ASCII));
    }

    private String sign(String nonce, String canonicalEmail, Purpose purpose, String code) {
        String input = String.join("\u0000", "camnect/email-code/v1", nonce, canonicalEmail, purpose.name(), code);
        return "v1." + nonce + "." + ENCODE.encodeToString(hmac(input));
    }

    private byte[] hmac(String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Email code signing unavailable", e);
        }
    }
}
