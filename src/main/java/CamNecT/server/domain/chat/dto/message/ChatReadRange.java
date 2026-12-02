package CamNecT.server.domain.chat.dto.message;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ChatReadRange(@NotNull @Positive Long firstMessageId, @NotNull @Positive Long lastMessageId) {}
