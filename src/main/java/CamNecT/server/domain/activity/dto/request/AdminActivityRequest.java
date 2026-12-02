package CamNecT.server.domain.activity.dto.request;

import CamNecT.server.domain.activity.model.enums.ActivityCategory;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

public record AdminActivityRequest(
        @NotNull(message = "카테고리는 필수입니다.")
        ActivityCategory category,

        @NotBlank(message = "제목은 필수입니다.")
        @Size(max = 200) String title,

        List<Long> tagIds,

        @Size(max = 100) String organizer,

        @Size(max = 300) String targetDescription,

        LocalDate applyStartDate,

        LocalDate applyEndDate,

        LocalDate resultAnnounceDate,

        @Size(max = 500) String officialUrl,

        @Size(max = 500) String thumbnailKey,

        @Size(max = 200) String contextTitle,

        String content
) {
    @AssertTrue(message = "신청 종료일은 시작일 이후여야 합니다.")
    @JsonIgnore
    public boolean isApplyPeriodValid() {
        return applyStartDate == null || applyEndDate == null || !applyEndDate.isBefore(applyStartDate);
    }

    @AssertTrue(message = "본문은 UTF-8 기준 65535바이트 이하여야 합니다.")
    @JsonIgnore
    public boolean isContentSizeValid() {
        return content == null || content.getBytes(StandardCharsets.UTF_8).length <= 65535;
    }
}