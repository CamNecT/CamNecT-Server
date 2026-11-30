package CamNecT.server.domain.users.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;

public record UserLastActiveDateResponse(
        Long userId,
        @Schema(description = "한국시간 기준 마지막 접속일. 기록 전에는 null입니다.", nullable = true)
        LocalDate lastActiveDate) {}
