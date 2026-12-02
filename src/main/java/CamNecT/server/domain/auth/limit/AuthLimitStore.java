package CamNecT.server.domain.auth.limit;

import java.util.List;

interface AuthLimitStore {
    record Bucket(String key, int capacity) {}

    boolean reserve(List<Bucket> buckets, int windowSeconds);
}
