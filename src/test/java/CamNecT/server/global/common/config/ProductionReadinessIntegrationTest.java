package CamNecT.server.global.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.auth.token-store=redis", "management.server.port=0", "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "spring.data.redis.connect-timeout=150ms", "spring.data.redis.timeout=150ms"
})
@ActiveProfiles({"prod", "test"})
class ProductionReadinessIntegrationTest {
    @LocalManagementPort int managementPort;
    @LocalServerPort int publicPort;

    @Test
    void unreachableRedisFailsReadinessOnManagementListenerOnly() throws Exception {
        var response = get(managementPort);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("DOWN").doesNotContain("components", "exception");
        assertThat(get(publicPort).statusCode()).isEqualTo(404);
    }

    static HttpResponse<String> get(int port) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + port + "/actuator/health/readiness");
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
