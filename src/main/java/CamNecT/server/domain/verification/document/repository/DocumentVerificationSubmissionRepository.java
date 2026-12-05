package CamNecT.server.domain.verification.document.repository;

import CamNecT.server.domain.verification.document.model.DocumentVerificationSubmission;
import CamNecT.server.domain.verification.document.model.DocumentType;
import CamNecT.server.domain.verification.document.model.VerificationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DocumentVerificationSubmissionRepository extends JpaRepository<DocumentVerificationSubmission, Long> {

    interface ReviewMailContent {
        String getEmail();
        DocumentType getDocType();
        String getReason();
    }

    @Query("""
            select u.email as email, s.docType as docType, s.rejectReason as reason
            from DocumentVerificationSubmission s join Users u on u.userId = s.userId
            where s.id = :id and s.status = :status
              and u.status <> CamNecT.server.domain.users.model.UserStatus.WITHDRAWN
              and not exists (select newer.id from DocumentVerificationSubmission newer
                              where newer.userId = s.userId and newer.id > s.id)
            """)
    Optional<ReviewMailContent> findCurrentReviewMail(long id, VerificationStatus status);

    @Modifying
    @Query("update DocumentVerificationSubmission s set s.submittedStudentNo = null where s.userId = :userId and s.submittedStudentNo is not null")
    void clearSubmittedStudentNumbers(@Param("userId") Long userId);

    List<DocumentVerificationSubmission> findByUserIdOrderBySubmittedAtDesc(Long userId);

    Optional<DocumentVerificationSubmission> findByIdAndUserId(Long id, Long userId);

    Page<DocumentVerificationSubmission> findByStatusOrderBySubmittedAtDesc(VerificationStatus status, Pageable pageable);

    Optional<DocumentVerificationSubmission> findTopByUserIdOrderBySubmittedAtDesc(Long userId);

    Optional<DocumentVerificationSubmission> findTopByUserIdAndStatusOrderBySubmittedAtDesc(Long userId, VerificationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DocumentVerificationSubmission s where s.id = :id")
    Optional<DocumentVerificationSubmission> findByIdForUpdate(@Param("id") Long id);
}
