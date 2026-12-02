package CamNecT.server.domain.verification.email.repository;

import CamNecT.server.domain.verification.email.model.EmailVerificationToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Pageable;

@Repository
public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, Long> {

    Optional<EmailVerificationToken> findTopByEmailAndUsedAtIsNullOrderByIdDesc(String email);

    Optional<EmailVerificationToken> findByActiveEmail(String activeEmail);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select token from EmailVerificationToken token where token.activeEmail = :activeEmail")
    Optional<EmailVerificationToken> findByActiveEmailForUpdate(
            @Param("activeEmail") String activeEmail
    );

    @Modifying(flushAutomatically = true)
    @Query("delete from EmailVerificationToken token where token.activeEmail = :activeEmail and token.usedAt is null")
    int deleteByActiveEmail(@Param("activeEmail") String activeEmail);

    @Query("""
            select t.id from EmailVerificationToken t
            where t.deliveryPending = true and t.nextDeliveryAt <= :now and t.expiresAt > :now
              and t.deliveryAttempts < 4 and t.attemptCount < 5 and t.usedAt is null
            order by t.nextDeliveryAt, t.id
            """)
    List<Long> findDueDeliveries(@Param("now") LocalDateTime now, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from EmailVerificationToken t where t.id = :id")
    Optional<EmailVerificationToken> lockDelivery(@Param("id") Long id);

    @Modifying
    @Query("""
            update EmailVerificationToken t set t.nextDeliveryAt = :next
            where t.id = :id and t.deliveryPending = true and t.deliveryAttempts = :attempt
            """)
    int scheduleRetry(@Param("id") Long id, @Param("attempt") int attempt, @Param("next") LocalDateTime next);

    @Modifying
    @Query("update EmailVerificationToken t set t.deliveryPending = false where t.id = :id")
    int markDelivered(@Param("id") Long id);

    void deleteByUser_UserId(Long userId);
}
