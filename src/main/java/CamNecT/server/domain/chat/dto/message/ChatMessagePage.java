package CamNecT.server.domain.chat.dto.message;

import java.util.List;

public record ChatMessagePage(List<ChatMessageResponseDto> messages, boolean hasMore, Long nextBeforeId, Long nextFromId) {}
