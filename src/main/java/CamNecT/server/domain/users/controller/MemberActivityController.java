package CamNecT.server.domain.users.controller;

import CamNecT.server.domain.users.dto.UserLastActiveDateResponse;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.ApiResponse;
import CamNecT.server.global.common.response.ErrorResponse;
import CamNecT.server.global.common.response.errorcode.bydomains.UserErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/users")
public class MemberActivityController {
    private final UserRepository users;

    @GetMapping("/{userId}/last-active-date")
    @Operation(summary = "회원 마지막 접속일 조회", description = "로그인한 회원이 회원 ID로 조회합니다. 기록 전에는 날짜가 null이며 탈퇴한 회원은 404입니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "44401 사용자를 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ApiResponse<UserLastActiveDateResponse> getMemberLastActiveDate(@PathVariable Long userId) {
        return ApiResponse.success(users.findActivityByUserIdAndStatusNot(userId, UserStatus.WITHDRAWN)
                .orElseThrow(() -> new CustomException(UserErrorCode.USER_NOT_FOUND)));
    }
}
