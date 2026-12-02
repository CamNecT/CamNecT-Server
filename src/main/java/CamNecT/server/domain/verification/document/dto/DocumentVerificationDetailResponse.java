package CamNecT.server.domain.verification.document.dto;

import CamNecT.server.domain.verification.document.model.DocumentType;
import CamNecT.server.domain.verification.document.model.VerificationStatus;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

public record DocumentVerificationDetailResponse(
        Long submissionId,
        DocumentType docType,
        VerificationStatus status,
        LocalDateTime submittedAt,
        LocalDateTime reviewedAt,
        String rejectReason,
        DocumentVerificationFileDto file,
        @Schema(description = "이 제출에 입력한 학번. 미입력 또는 이전 제출은 null입니다.", nullable = true, example = "012345678")
        String studentNo
) {}
