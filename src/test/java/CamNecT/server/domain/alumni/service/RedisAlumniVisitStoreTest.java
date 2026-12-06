package CamNecT.server.domain.alumni.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "READINESS_TEST_REDIS_PORT", matches = "[0-9]+")
class RedisAlumniVisitStoreTest {
    @Test
    void concurrentRequestsShareTheVisitAndOnlyAnIdleFirstPageRotatesIt() throws Exception {
        int port = Integer.parseInt(System.getenv("READINESS_TEST_REDIS_PORT"));
        var connection = new LettuceConnectionFactory("127.0.0.1", port);
        connection.afterPropertiesSet();
        var redis = new StringRedisTemplate(connection);
        var prefix = "test:alumni:" + UUID.randomUUID() + ":";
        String key = prefix + "alumni:visit:1";
        var clock = Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var calls = IntStream.range(0, 12).mapToObj(i -> (Callable<String>) () ->
                    new RedisAlumniVisitStore(redis, Clock.offset(clock, Duration.ofSeconds(i)), prefix)
                            .visitStart(1, true).toString()).toList();
            var results = pool.invokeAll(calls);
            String original = results.getFirst().get();
            for (var result : results) assertThat(result.get()).isEqualTo(original);

            var later = new RedisAlumniVisitStore(redis, Clock.offset(clock, Duration.ofHours(1)), prefix);
            var idleTtl = AlumniVisitStore.RETENTION.minus(AlumniVisitStore.IDLE);
            redis.expire(key, idleTtl);
            assertThat(later.visitStart(1, false).toString()).isEqualTo(original);
            assertThat(later.visitStart(1, true).toString()).isEqualTo(original);
            redis.expire(key, idleTtl);
            assertThat(later.visitStart(1, true).toString()).isNotEqualTo(original);
        } finally {
            redis.delete(key);
            connection.destroy();
        }
    }
}
