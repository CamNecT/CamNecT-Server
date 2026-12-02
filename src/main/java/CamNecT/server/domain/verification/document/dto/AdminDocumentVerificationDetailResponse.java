package CamNecT.server.domain.verification.document.dto;

import CamNecT.server.domain.verification.document.model.DocumentType;
import CamNecT.server.domain.verification.document.model.VerificationStatus;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

public record AdminDocumentVerificationDetailResponse(
        Long submissionId,
        VerificationStatus status,
        DocumentType docType,
        LocalDateTime submittedAt,
        LocalDateTime reviewedAt,
        String rejectReason,

        Long userId,
        String username,
        String email,
        String name,

        @Schema(description = "프로필에 저장된 학번", nullable = true)
        String studentNo,
        @Schema(description = "이 제출에서 신청자가 입력한 학번. 미입력 또는 이전 제출은 null입니다.", nullable = true, example = "012345678")
        String submittedStudentNo,
        Integer yearLevel,
        Long institutionId,
        Long majorId,

        String originalFilename,
        String contentType,
        long size
) {}
