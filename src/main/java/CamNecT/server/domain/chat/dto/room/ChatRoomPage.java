package CamNecT.server.domain.chat.dto.room;

import java.time.LocalDateTime;
import java.util.List;

public record ChatRoomPage(List<ChatRoomListDetailDto> chatRoomList, long totalUnreadCount, boolean requestExists,
                           LocalDateTime nextCursorTime, Long nextCursorRoomId) {}
