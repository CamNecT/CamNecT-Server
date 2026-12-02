package CamNecT.server.domain.verification.document.dto;

import CamNecT.server.domain.verification.document.model.DocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record SubmitDocumentVerificationRequest(
        @Schema(description = "제출할 증명서 종류", example = "ENROLLMENT_CERTIFICATE")
        @NotNull DocumentType docType,
        @Schema(description = "문서 업로드 URL을 발급받을 때 응답한 fileKey 한 개")
        @NotEmpty String documentKey,
        @Schema(description = "제출자가 입력한 9자리 학번. 생략하거나 null로 제출할 수 있습니다.",
                types = {"string", "null"}, minLength = 9, maxLength = 9, nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED, example = "012345678")
        @Pattern(regexp = "^[0-9]{9}$", message = "학번은 숫자 9자리여야 합니다.") String studentNo
) {}
