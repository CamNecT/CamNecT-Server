package CamNecT.server.domain.auth.limit;

import CamNecT.server.domain.auth.dto.account.FindUsernameRequest;
import CamNecT.server.domain.auth.dto.login.LoginRequest;
import CamNecT.server.domain.auth.dto.signup.SendSignupEmailRequest;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthRequestLimitAdviceTest {
    private final InMemoryAuthLimitStore store = new InMemoryAuthLimitStore(Clock.systemUTC());
    private final AuthLimitProperties limits = new AuthLimitProperties(3, 1, 3, 1, 2, 20, 20);

    @Test
    void sharedNetworkAllowsDifferentAccountsAndSharesAccountLimitsAcrossCallers() {
        var first = caller("192.0.2.10");
        var second = caller("192.0.2.11");
        send(first, new LoginRequest("First", "placeholder"));
        send(first, new LoginRequest("Second", "placeholder"));
        limited(second, new LoginRequest(" FIRST ", "placeholder"));
        send(second, new LoginRequest("Third", "placeholder"));
    }

    @Test
    void recoveryAndSignupShareRecipientAndTotalBudget() {
        var first = caller("192.0.2.10");
        var second = caller("192.0.2.11");
        send(first, new SendSignupEmailRequest("first@example.test"));
        limited(second, new FindUsernameRequest("first", " FIRST@example.test "));
        send(second, new FindUsernameRequest("second", "second@example.test"));
        limited(first, new SendSignupEmailRequest("third@example.test"));
    }

    private AuthRequestLimitAdvice caller(String ip) {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr(ip);
        return new AuthRequestLimitAdvice(request, store, limits, "local-test-secret", "test:");
    }

    private void send(AuthRequestLimitAdvice advice, Object request) {
        advice.afterBodyRead(request, null, null, request.getClass(), null);
    }

    private void limited(AuthRequestLimitAdvice advice, Object request) {
        assertThatThrownBy(() -> send(advice, request)).isInstanceOfSatisfying(CustomException.class,
                ex -> org.assertj.core.api.Assertions.assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
    }
}
