package CamNecT.server.global.common.config;

import org.springframework.boot.actuate.health.AbstractHealthIndicator;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

@Component("redisHealthIndicator")
@Profile("prod")
class RedisPingHealthIndicator extends AbstractHealthIndicator {
    private final RedisConnectionFactory connections;

    RedisPingHealthIndicator(RedisConnectionFactory connections) {
        this.connections = connections;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        try (RedisConnection connection = connections.getConnection()) {
            builder.status("PONG".equals(connection.ping()) ? Status.UP : Status.DOWN);
        }
    }
}
