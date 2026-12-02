package CamNecT.server.domain.auth.limit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AuthMailRetryBudget {
    private final AuthLimitStore store;
    private final AuthLimitStore.Bucket total;

    public AuthMailRetryBudget(AuthLimitStore store, AuthLimitProperties limits,
                               @Value("${app.auth.redis.key-prefix:camnect:auth:session:}") String prefix) {
        this.store = store;
        this.total = total(prefix + "rate:", limits.mailTotal());
    }

    static AuthLimitStore.Bucket total(String prefix, int capacity) {
        return new AuthLimitStore.Bucket(prefix + "{mail}:total", capacity);
    }

    public boolean reserve() {
        return store.reserve(List.of(total), 600);
    }
}
