package CamNecT.server.domain.auth.limit;

import CamNecT.server.domain.auth.controller.AuthController;
import CamNecT.server.domain.auth.dto.account.FindUsernameRequest;
import CamNecT.server.domain.auth.dto.login.LoginRequest;
import CamNecT.server.domain.auth.dto.password.SendPasswordResetEmailRequest;
import CamNecT.server.domain.auth.dto.signup.SendSignupEmailRequest;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Type;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@ControllerAdvice(assignableTypes = AuthController.class)
public class AuthRequestLimitAdvice extends RequestBodyAdviceAdapter {
    private static final Set<Type> LIMITED = Set.of(LoginRequest.class, SendSignupEmailRequest.class,
            SendPasswordResetEmailRequest.class, FindUsernameRequest.class);
    private final HttpServletRequest request;
    private final AuthLimitStore store;
    private final AuthLimitProperties limits;
    private final SecretKeySpec digestKey;
    private final String prefix;

    public AuthRequestLimitAdvice(HttpServletRequest request, AuthLimitStore store, AuthLimitProperties limits,
                                  @Value("${jwt.secret}") String secret,
                                  @Value("${app.auth.redis.key-prefix:camnect:auth:session:}") String prefix) {
        this.request = request;
        this.store = store;
        this.limits = limits;
        this.digestKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.prefix = prefix + "rate:";
    }

    @Override
    public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
        return LIMITED.contains(type);
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage input, MethodParameter parameter, Type type,
                                Class<? extends HttpMessageConverter<?>> converter) {
        String caller = request.getRemoteAddr();
        boolean sharedProxy = isInternalPeer(caller);
        boolean allowed;
        if (body instanceof LoginRequest login) {
            allowed = store.reserve(List.of(bucket("login", "caller", caller, sharedProxy ? limits.loginPerSharedProxy() : limits.loginPerCaller()),
                    bucket("login", "account", login.username(), limits.loginPerAccount())), 60);
        } else {
            String recipient = switch (body) {
                case SendSignupEmailRequest signup -> signup.email();
                case SendPasswordResetEmailRequest reset -> reset.email();
                case FindUsernameRequest recovery -> recovery.email();
                default -> throw new IllegalStateException("Unknown email request");
            };
            allowed = store.reserve(List.of(bucket("mail", "caller", caller, sharedProxy ? limits.mailPerSharedProxy() : limits.mailPerCaller()),
                    bucket("mail", "recipient", recipient, limits.mailPerRecipient()),
                    new AuthLimitStore.Bucket(prefix + "{mail}:total", limits.mailTotal())), 600);
        }
        if (!allowed) throw new CustomException(ErrorCode.TOO_MANY_REQUESTS);
        return body;
    }

    // The servlet container supplies the peer IP. An unconfigured private reverse proxy may represent many users.
    private boolean isInternalPeer(String caller) {
        if (caller == null) return true;
        try {
            InetAddress address = InetAddress.getByName(caller);
            byte[] bytes = address.getAddress();
            boolean uniqueLocalV6 = bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
            return address.isLoopbackAddress() || address.isSiteLocalAddress() || uniqueLocalV6;
        } catch (UnknownHostException ex) {
            return true;
        }
    }

    private AuthLimitStore.Bucket bucket(String group, String dimension, String value, int capacity) {
        String namespace = prefix + "{" + group + "}:" + dimension + ":";
        String canonical = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(digestKey);
            byte[] digest = mac.doFinal((namespace + canonical).getBytes(StandardCharsets.UTF_8));
            return new AuthLimitStore.Bucket(namespace + HexFormat.of().formatHex(digest), capacity);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Rate-limit key unavailable", ex);
        }
    }
}
