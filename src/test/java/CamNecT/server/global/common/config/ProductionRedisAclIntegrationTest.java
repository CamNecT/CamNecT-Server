package CamNecT.server.global.common.config;

import CamNecT.server.domain.auth.limit.AuthMailRetryBudget;
import CamNecT.server.domain.users.model.UserProfile;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserProfileRepository;
import CamNecT.server.domain.users.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.lettuce.core.RedisCommandExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.auth.token-store=redis", "app.auth.redis.key-prefix=camnect:prod:auth:session:",
        "app.auth.rate-limit.login-per-account=1", "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=${ACL_TEST_REDIS_PORT}", "spring.data.redis.username=camnect-app",
        "spring.data.redis.password=test-app"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("valkeyTestEnabled")
class ProductionRedisAclIntegrationTest {
    private static final String PREFIX = "camnect:prod:auth:session:";
    private static final String PASSWORD = "test-password";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TransactionTemplate transactions;
    @Autowired UserRepository users;
    @Autowired UserProfileRepository profiles;
    @Autowired PasswordEncoder passwords;
    @Autowired StringRedisTemplate redis;
    @Autowired AuthMailRetryBudget mailBudget;

    // A missing port on Actions must fail Spring startup instead of silently skipping the contract.
    static boolean valkeyTestEnabled() {
        return Boolean.parseBoolean(System.getenv("GITHUB_ACTIONS")) || System.getenv("ACL_TEST_REDIS_PORT") != null;
    }

    @Test
    void loginDiscoveryRefreshAndLogoutUseTheRestrictedAppAccount() throws Exception {
        Users viewer = member();
        Users alumnus = member();
        var credentials = Map.of("username", viewer.getUsername(), "password", PASSWORD);
        JsonNode login = response(postJson("/api/auth/login", credentials));
        String sessionKey = PREFIX + "v2:{" + viewer.getUserId() + "}";
        assertThat(redis.opsForHash().size(sessionKey)).isPositive();
        assertThat(redis.getExpire(sessionKey)).isPositive();
        postJson("/api/auth/login", credentials).andExpect(status().isTooManyRequests());

        mvc.perform(get("/api/alumni").param("name", alumnus.getName())
                        .header("Authorization", "Bearer " + login.required("accessToken").textValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].userId").value(alumnus.getUserId()));

        JsonNode refreshed = response(postJson("/api/auth/refresh",
                Map.of("refreshToken", login.required("refreshToken").textValue()))).required("data");
        String bearer = "Bearer " + refreshed.required("accessToken").textValue();
        mvc.perform(post("/api/auth/logout").header("Authorization", bearer)).andExpect(status().isOk());
        assertThat(redis.hasKey(sessionKey)).isFalse();
        mvc.perform(get("/api/alumni").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test
    void accountRecoveryAndMailRetryShareTheRateLimitKey() throws Exception {
        Users member = member();
        postJson("/api/auth/username/find", Map.of("name", member.getName(), "email", member.getEmail()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(member.getUsername()));
        String key = PREFIX + "rate:{mail}:total";
        long beforeRetry = Long.parseLong(redis.opsForValue().get(key));
        assertThat(mailBudget.reserve()).isTrue();
        assertThat(redis.opsForValue().get(key)).isEqualTo(Long.toString(beforeRetry + 1));
        assertThat(redis.getExpire(key)).isPositive();
    }

    @Test
    void appCannotUseTheFormerDiscoveryStringKeyOrAKeyOutsideItsNamespace() {
        var readString = new DefaultRedisScript<>("return redis.call('GET', KEYS[1])", String.class);
        assertThatThrownBy(() -> redis.execute(readString, List.of(PREFIX + "alumni:visit:1")))
                .rootCause().isInstanceOf(RedisCommandExecutionException.class)
                .hasMessageMatching("(?is).*(ACL failure|NOPERM).*");
        assertThatThrownBy(() -> redis.opsForHash().size("outside-auth-namespace"))
                .rootCause().isInstanceOf(RedisCommandExecutionException.class).hasMessageContaining("NOPERM");
    }

    private Users member() {
        String username = "acl-" + UUID.randomUUID();
        return transactions.execute(status -> {
            Users member = users.save(Users.builder().username(username).name(username)
                    .email(username + "@example.com").passwordHash(passwords.encode(PASSWORD))
                    .status(UserStatus.ACTIVE).build());
            profiles.save(UserProfile.builder().user(member).build());
            return member;
        });
    }

    private ResultActions postJson(String path, Map<String, String> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

    private JsonNode response(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
}
