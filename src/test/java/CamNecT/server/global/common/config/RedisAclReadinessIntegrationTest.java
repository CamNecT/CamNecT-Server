package CamNecT.server.global.common.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthEndpointGroups;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.auth.token-store=redis", "management.server.port=0", "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=${READINESS_TEST_REDIS_PORT}", "spring.data.redis.username=readiness",
        "spring.data.redis.password=test-readiness"
})
@ActiveProfiles({"prod", "test"})
@EnabledIfEnvironmentVariable(named = "READINESS_TEST_REDIS_PORT", matches = "\\d+")
class RedisAclReadinessIntegrationTest {
    @LocalManagementPort int port;
    @Autowired RedisConnectionFactory connections;
    @Autowired HealthEndpointGroups groups;

    @Test
    void pingOnlyUserPassesReadinessWithoutServerInfoAccess() throws Exception {
        try (var connection = connections.getConnection()) {
            assertThat(connection.ping()).isEqualTo("PONG");
            assertThatThrownBy(() -> connection.serverCommands().info("server")).hasStackTraceContaining("NOPERM");
        }
        var readiness = groups.get("readiness");
        assertThat(readiness.isMember("db")).isTrue();
        assertThat(readiness.isMember("readinessState")).isTrue();
        var response = ProductionReadinessIntegrationTest.get(port);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("UP").doesNotContain("components", "exception");
    }
}
