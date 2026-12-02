package CamNecT.server.domain.activity.dto.request;

import CamNecT.server.domain.activity.model.enums.ActivityCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.AssertTrue;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.nio.charset.StandardCharsets;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ActivityRequest(
        @NotNull(message = "카테고리는 필수입니다.")
        ActivityCategory category,

        @NotBlank(message = "제목은 필수입니다.")
        @Size(max = 200, message = "제목은 200자 이하여야 합니다.")
        String title,

        List<@Positive(message = "태그 ID는 양수여야 합니다.") Long> tagIds,
        String content,
        String thumbnailKey,
        List<String> attachmentKey
) {
    @AssertTrue(message = "본문은 UTF-8 기준 65535바이트 이하여야 합니다.")
    @JsonIgnore
    public boolean isContentSizeValid() {
        return content == null || content.getBytes(StandardCharsets.UTF_8).length <= 65535;
    }
}
