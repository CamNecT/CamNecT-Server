package CamNecT.server.global.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

import static org.assertj.core.api.Assertions.assertThat;

class AnnouncementCorsTest {
    private final CorsFilter filter = new CorsFilter(new CorsConfig().corsConfigurationSource());

    @ParameterizedTest
    @ValueSource(strings = {"https://camnect.site", "https://www.camnect.site", "https://camnect-web.vercel.app", "http://localhost:5173"})
    void permittedClientsCanSendTheAnnouncementRetryKey(String origin) throws Exception {
        var response = preflight(origin, "authorization, content-type, idempotency-key");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(origin);
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
                .containsIgnoringCase("authorization").containsIgnoringCase("content-type").containsIgnoringCase("idempotency-key");
    }

    @Test void legacyClientsCanStillSendWithoutAKey() throws Exception {
        var response = preflight("https://camnect.site", "authorization, content-type");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS)).containsIgnoringCase("authorization");
    }

    @Test void unknownOriginCannotSendTheRetryKey() throws Exception {
        var response = preflight("https://untrusted.example", "idempotency-key");
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    private MockHttpServletResponse preflight(String origin, String headers) throws Exception {
        var request = new MockHttpServletRequest("OPTIONS", "/api/notifications/event");
        request.addHeader(HttpHeaders.ORIGIN, origin);
        request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST");
        request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, headers);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
