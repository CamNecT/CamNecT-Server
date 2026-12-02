package CamNecT.server.domain.alumni.dto.response;

import CamNecT.server.domain.alumni.dto.UserProfileDto;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

public record AlumniPreviewResponse(
        Long userId,
        String userName,
        UserProfileDto userProfile,
        List<String> tagList,
        Boolean hasChat,
        @Schema(description = "마지막 접속 시각(한국 시간). 로그인할 때 기록하고 일반 접속은 직전 기록이 5분보다 오래된 경우 갱신합니다. 기록이 없으면 null입니다.",
                nullable = true, example = "2026-12-02T15:04:05")
        LocalDateTime lastAccessAt
) {
}
