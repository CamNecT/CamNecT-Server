package CamNecT.server.domain.users.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@DynamicUpdate
@Table(
        name = "Users",
        indexes = @Index(name = "idx_users_status_user_id", columnList = "status,user_id")
) // 테이블명
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // JPA 기본 생성자
@AllArgsConstructor
@Builder
public class Users {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long userId;

    //실질적 아이디라고 생각하시면 됩니다. -> 간단화해서 이메일을 아이디처럼..?
    @Column(name = "username", nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "email", unique = true)
    private String email;

    @Column(name = "phone_num", length = 11)
    private String phoneNum;

    @Column(name = "phone_verified_at")
    private LocalDateTime phoneVerifiedAt;

    public boolean isPhoneVerified() {
        return phoneNum != null && phoneVerifiedAt != null;
    }

    public boolean changePhone(String normalizedPhone) {
        if (java.util.Objects.equals(phoneNum, normalizedPhone)) return false;
        phoneNum = normalizedPhone;
        phoneVerifiedAt = null;
        return true;
    }

    public void verifyPhone(LocalDateTime verifiedAt) {
        if (phoneNum == null) throw new IllegalStateException("Phone number is required");
        phoneVerifiedAt = verifiedAt;
    }

    @Builder.Default //
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private UserStatus status = UserStatus.ADMIN_PENDING;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private UserRole role = UserRole.USER;

    // Only the conditional activity update writes this column; a stale profile save must not reset it.
    @JsonIgnore
    @Column(name = "last_active_date", updatable = false)
    private LocalDate lastActiveDate;

    @CreationTimestamp // 생성 시 자동으로 시간 입력
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp // 수정 시 자동으로 시간 업데이트
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;



    @Column(name = "last_access_at")
    private LocalDateTime lastAccessAt;

    public void markAccess(LocalDateTime at) {
        if (lastAccessAt == null || at.isAfter(lastAccessAt)) lastAccessAt = at;
    }

    public void changeStatus(UserStatus newStatus) {
        this.status = newStatus;
    }

    public void updateName(String name) {
        if (name == null) return;
        String n = name.trim();
        if (!n.isBlank()) this.name = n;
    }

    public void changePasswordHash(String encoded) { this.passwordHash = encoded; }

    //회원 탈퇴
    public void withdrawAnonymize(
            String name,
            String username,
            String email,
            UserStatus status
    ) {
        this.name = name;
        this.username = username;
        this.email = email;
        this.status = status;
        this.phoneNum = null;
        this.phoneVerifiedAt = null;
    }
}
