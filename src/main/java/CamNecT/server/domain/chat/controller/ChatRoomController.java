package CamNecT.server.domain.chat.controller;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDateTime;
import CamNecT.server.domain.chat.dto.room.ChatRoomListDetailDto;
import CamNecT.server.domain.chat.dto.room.ChatRoomBulkExitRequest;
import CamNecT.server.domain.chat.dto.room.ChatRoomListResponseDto;
import CamNecT.server.domain.chat.dto.room.ChatRoomWithDetailDto;
import CamNecT.server.domain.chat.dto.room.ChatRoomPage;
import CamNecT.server.domain.chat.model.ChatRequest;
import CamNecT.server.domain.chat.dto.message.ChatMessagePage;
import CamNecT.server.domain.chat.dto.message.ChatReadRange;
import CamNecT.server.domain.chat.dto.message.ChatReadResult;
import CamNecT.server.domain.chat.repository.ChatRequestRepository;
import CamNecT.server.domain.chat.service.ChatService;
import CamNecT.server.domain.chat.service.ChatRoomEntryService;
import CamNecT.server.global.common.auth.SessionId;
import CamNecT.server.global.common.auth.UserId;
import CamNecT.server.global.common.response.ApiResponse;
import CamNecT.server.global.common.response.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.validation.annotation.Validated;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/chat")
@Tag(name = "Chat Room", description = "채팅방 조회 및 입장 API")
@Validated
public class ChatRoomController {

    private final ChatService chatService;
    private final ChatRequestRepository chatRequestRepository;
    private final ChatRoomEntryService roomEntryService;

    @Operation(summary = "내 채팅방 목록 조회", description = "참여 중인 모든 채팅방 목록과 전체 안 읽은 메시지 수를 반환합니다. 요청 타입(COFFEE_CHAT, TEAM_RECRUIT)의 리스트를 조회합니다. 아무것도 넘기지 않을 시 전체 조회합니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 허용되지 않은 type enum 값", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "40100 유효하지 않거나 만료된 JWT / 41103 인증 헤더 오류 또는 토큰 사용자 없음 / 41104 토큰 타입 누락 / 41106 허용되지 않은 토큰 타입", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "41302 정지된 사용자", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "50000 채팅방·미읽음·상대 프로필 조회 또는 내부 오류", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/rooms")
    @Transactional(readOnly = true)
    public ApiResponse<ChatRoomListResponseDto> roomList(
            @UserId Long userId,
            @RequestParam(name = "type", required = false) ChatRequest.RequestType type
    ) {

        List<ChatRoomListDetailDto> roomList = chatService.getChatRoomList(userId, type);
        long totalUnreadCount = roomList.stream().mapToLong(ChatRoomListDetailDto::getUnreadCount).sum();
        ChatRequest.RequestStatus pending = ChatRequest.RequestStatus.WAITING;
        boolean requestExists = chatRequestRepository.existsReceivedPending(userId, pending, type);

        ChatRoomListResponseDto response = ChatRoomListResponseDto.builder()
                .chatRoomList(roomList)
                .totalUnreadCount(totalUnreadCount)
                .requestExists(requestExists)
                .build();

        return ApiResponse.success(response);
    }


    @Operation(summary = "내 채팅방 목록 페이지 조회", description = "마지막 활동 시각과 방 ID를 함께 넘겨 다음 페이지를 조회합니다. 전체 미읽음은 선택한 요청 타입 기준입니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 방 목록 커서 또는 페이지 크기", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/rooms/page")
    public ApiResponse<ChatRoomPage> roomPage(@UserId Long userId,
            @RequestParam(required = false) ChatRequest.RequestType type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime cursorTime,
            @RequestParam(required = false) @Positive Long cursorRoomId,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int limit) {
        return ApiResponse.success(chatService.getRoomPage(userId, type, cursorTime, cursorRoomId, limit));
    }

    @Operation(summary = "채팅방 상세 조회 (입장)", description = "상대방 정보와 채팅 내역을 불러옵니다. firstUnreadMessageId는 입장 직전의 첫 미읽음 메시지 ID입니다. 같은 세션에서 방을 구독하는 동안 재조회해도 이 값을 유지합니다. autoRead=false는 읽음 상태를 보존하며 클라이언트가 표시 후 읽음 확인을 보냅니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 채팅방 ID 형식", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "40100 유효하지 않거나 만료된 JWT / 41103 인증 헤더 오류 또는 토큰 사용자 없음 / 41104 토큰 타입 누락 / 41106 허용되지 않은 토큰 타입", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "41302 정지된 사용자", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "48402 채팅방이 없거나 참여·조회 가능한 사용자가 아님", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "50000 채팅 내역 읽음 처리·프로필 조회 또는 내부 오류", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/room/{roomId}")
    public ApiResponse<ChatRoomWithDetailDto> joinRoom(@Parameter(description = "채팅방 ID") @PathVariable @Positive Long roomId,
                                                      @UserId Long userId, @Parameter(hidden = true) @SessionId String sessionId,
                                                      @RequestParam(defaultValue = "true") boolean autoRead) {

        ChatRoomWithDetailDto response = roomEntryService.getRoomWithDetails(roomId, userId, sessionId, autoRead);

        return ApiResponse.success(response);
    }

    @Operation(summary = "메시지 이력 페이지 조회", description = "기본은 최근 메시지입니다. beforeId 이전 또는 fromId 이상을 요청할 수 있습니다. 결과는 시간순이고 hasMore는 요청 방향 기준입니다. 이력 조회는 읽음 상태를 변경하지 않습니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 메시지 커서 또는 페이지 크기", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "48402 참여 중인 채팅방을 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/room/{roomId}/messages")
    public ApiResponse<ChatMessagePage> messages(@UserId Long userId, @PathVariable @Positive Long roomId,
            @RequestParam(required = false) @Positive Long beforeId, @RequestParam(required = false) @Positive Long fromId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return ApiResponse.success(chatService.getMessagePage(roomId, userId, beforeId, fromId, limit));
    }

    @Operation(summary = "화면에 표시한 메시지 범위 읽음 확인", description = "첫 미읽음을 포함하는 연속 구간만 반영합니다. 응답의 firstUnreadMessageId부터 다음 구간을 조회할 수 있습니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 메시지 범위 또는 다른 방의 메시지 ID", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "48302 해당 방의 읽음 상태를 변경할 권한이 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @PutMapping("/room/{roomId}/read")
    public ApiResponse<ChatReadResult> acknowledge(@UserId Long userId, @PathVariable @Positive Long roomId,
                                                    @Valid @RequestBody ChatReadRange range) {
        return ApiResponse.success(chatService.acknowledgeMessages(roomId, userId, range));
    }

    @Operation(summary = "채팅방 종료", description = "해당 채팅방을 종료합니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 채팅방 ID 형식", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "40100 유효하지 않거나 만료된 JWT / 41103 인증 헤더 오류 또는 토큰 사용자 없음 / 41104 토큰 타입 누락 / 41106 허용되지 않은 토큰 타입", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "41302 정지된 사용자", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "48402 채팅방이 없거나 참여자가 아님 / 48404 연결된 요청 정보 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "50000 채팅방 종료 또는 내부 오류", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @PatchMapping("/room/{roomId}/close")
    public ApiResponse<Void> closeRoom(@Parameter(description = "채팅방 ID") @PathVariable @Positive Long roomId, @UserId Long userId) {
        chatService.closeChatRoom(roomId, userId);
        return ApiResponse.success(null);
    }

    @Operation(summary = "종료된 채팅방 일괄 나가기", description = "종료된 채팅방 1~100개에서 본인만 퇴장합니다. 중복 ID와 이미 퇴장한 방은 성공 처리합니다. 진행 중인 방, 존재하지 않는 방 또는 본인이 참여하지 않은 방이 포함되면 전체 요청을 취소합니다. 채팅방·요청을 종료하거나 ROOM_CLOSED 이벤트를 다시 발행하지 않습니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "전체 퇴장 성공 (이미 퇴장한 방 포함)", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 방 ID 목록 검증 실패 / 48007 종료되지 않은 채팅방 포함", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "인증 정보가 없거나 유효하지 않음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "접근이 제한된 사용자", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "48402 채팅방이 없거나 참여자가 아님", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "415", description = "41500 지원하지 않는 요청 Content-Type", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @PatchMapping("/rooms/exit")
    public ApiResponse<Void> exitClosedRooms(@Valid @RequestBody ChatRoomBulkExitRequest request, @UserId Long userId) {
        chatService.exitClosedChatRooms(request.roomIds(), userId);
        return ApiResponse.success(null);
    }

    @Operation(summary = "채팅방 개별 나가기 (퇴장)", description = "해당 채팅방을 나갑니다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "요청 성공", useReturnTypeSchema = true),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "40000 잘못된 채팅방 ID 형식", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "40100 유효하지 않거나 만료된 JWT / 41103 인증 헤더 오류 또는 토큰 사용자 없음 / 41104 토큰 타입 누락 / 41106 허용되지 않은 토큰 타입", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "41302 정지된 사용자", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "48402 채팅방이 없거나 참여자가 아님 / 48404 연결된 요청 정보 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "50000 채팅방 퇴장·요청 종료 또는 내부 오류", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @PatchMapping({"/room/{roomId}/exit", "/room/{roomId}/complete-exit"})
    public ApiResponse<Void> exitRoom(@Parameter(description = "채팅방 ID") @PathVariable @Positive Long roomId, @UserId Long userId) {
        chatService.exitOfChatRoom(roomId, userId);
        return ApiResponse.success(null);
    }
}
