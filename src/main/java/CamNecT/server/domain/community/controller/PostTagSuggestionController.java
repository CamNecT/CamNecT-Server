package CamNecT.server.domain.community.controller;

import CamNecT.server.domain.community.service.PostTagSuggestionService;
import CamNecT.server.domain.community.service.PostTagSuggestionService.Draft;
import CamNecT.server.domain.community.service.PostTagSuggestionService.Suggestion;
import CamNecT.server.global.common.auth.UserId;
import CamNecT.server.global.common.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/community/posts")
public class PostTagSuggestionController {
    private final PostTagSuggestionService suggestions;

    @Operation(summary = "작성 중인 글의 선택 가능한 추천 태그 조회",
            description = "제목·본문과 선택 이미지 한 장을 분석합니다. 이미지 단독 요청은 제목과 본문에 빈 문자열을 전달합니다. 추천 요청 후에도 같은 첨부 키로 글을 등록할 수 있습니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "추천 목록", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 요청 / 49010 만료되거나 사용한 티켓 / 49011 파일 정보 불일치 / 49020 빈 파일"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "49401 업로드한 이미지 없음 / 49410 사용 가능한 티켓 없음"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "413", description = "49005 추천 이미지 용량 초과"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "415", description = "49004 지원하지 않는 이미지 형식"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "49902 이미지 저장소 읽기 실패"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "50351 판독기가 사용 중이거나 응답하지 않습니다.")
    })
    @PostMapping("/tag-suggestions")
    public ApiResponse<List<Suggestion>> suggest(@UserId Long userId, @Valid @RequestBody Draft draft, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.success(suggestions.suggest(userId, draft));
    }
}
