package CamNecT.server.domain.alumni.service;

import java.time.Duration;
import java.time.LocalDateTime;

public interface AlumniVisitStore {
    Duration IDLE = Duration.ofHours(1);
    Duration RETENTION = Duration.ofDays(7);

    LocalDateTime visitStart(long viewerId, boolean firstPage);
}
