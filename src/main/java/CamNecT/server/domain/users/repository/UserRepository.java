package CamNecT.server.domain.users.repository;

import CamNecT.server.domain.users.dto.UserLastActiveDateResponse;
import CamNecT.server.domain.users.model.UserRole;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.Users;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<Users, Long> {
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE users SET last_active_date = :today
            WHERE user_id = :userId AND (last_active_date IS NULL OR last_active_date < :today)
            """, nativeQuery = true)
    int advanceLastActiveDate(@Param("userId") Long userId, @Param("today") LocalDate today);

    Optional<UserLastActiveDateResponse> findActivityByUserId(Long userId);
    Optional<UserLastActiveDateResponse> findActivityByUserIdAndStatusNot(Long userId, UserStatus status);

    Optional<Users> findByUserId(Long userId);
    Optional<Users> findByEmail(String email);
    Optional<Users> findByUsername(String username);
    @Query("select u.userId from Users u where u.email = :email")
    Optional<Long> findUserIdByEmail(@Param("email") String email);
    @Query("select u.userId from Users u where u.username = :username")
    Optional<Long> findUserIdByUsername(@Param("username") String username);
    @Query("select u.status from Users u where u.userId = :userId")
    Optional<UserStatus> findStatusByUserId(@Param("userId") Long userId);
    boolean existsByEmail(String email);
    boolean existsByUsername(String username);
    boolean existsByName(String name);
    boolean existsByUserIdAndRole(Long userId, UserRole role);

    @Modifying
    @Transactional
    @Query(value = """
            UPDATE users SET last_access_at = :now
            WHERE user_id = :userId AND (last_access_at IS NULL OR last_access_at < :cutoff)
            """, nativeQuery = true)
    int updateLastAccess(@Param("userId") Long userId, @Param("now") LocalDateTime now, @Param("cutoff") LocalDateTime cutoff);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u.userId from Users u where u.userId = :userId")
    void lockUserRow(@Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Users u where u.userId = :userId")
    Optional<Users> findByIdForUpdate(@Param("userId") Long userId);

    @Query("""
            select u.userId
            from Users u
            where u.status = :status
              and u.userId > :lastSeenUserId
            order by u.userId asc
            """)
    Slice<Long> findUserIdsByStatusAndUserIdGreaterThan(
            @Param("status") UserStatus status,
            @Param("lastSeenUserId") Long lastSeenUserId,
            Pageable pageable
    );
}
