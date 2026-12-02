package CamNecT.server.domain.auth.repository;

import CamNecT.server.domain.auth.model.UsernameRecoveryMail;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UsernameRecoveryMailRepository extends JpaRepository<UsernameRecoveryMail, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from UsernameRecoveryMail m where m.userId = :id")
    Optional<UsernameRecoveryMail> findLocked(@Param("id") Long id);

    @Query("select m.userId from UsernameRecoveryMail m where m.nextAttemptAt <= :now order by m.nextAttemptAt, m.userId")
    List<Long> due(@Param("now") LocalDateTime now, Pageable page);
}
