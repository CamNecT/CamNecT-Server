package CamNecT.server.global.websocket;

import org.springframework.context.ApplicationEventPublisher;
import CamNecT.server.global.jwt.service.TokenSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class ChatSocketSessions implements WebSocketHandlerDecoratorFactory, ExecutorChannelInterceptor {
    private final TokenSessionService tokenSessions;
    public record Closed(String socketId) {}

    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Map<String, WebSocketSession> sockets = new ConcurrentHashMap<>();

    @Override
    public WebSocketHandler decorate(WebSocketHandler delegate) {
        return new WebSocketHandlerDecorator(delegate) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sockets.put(session.getId(), session);
                try {
                    super.afterConnectionEstablished(session);
                } catch (Exception ex) {
                    sockets.remove(session.getId(), session);
                    throw ex;
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                sockets.remove(session.getId(), session);
                super.afterConnectionClosed(session, status);
            }
        };
    }

    @EventListener
    public void onRevoke(TokenSessionService.Revoked event) {
        for (var socket : sockets.values()) {
            var attrs = socket.getAttributes();
            if (event.userId().equals(attrs.get("userId")) &&
                    (event.sessionId() == null || event.sessionId().equals(attrs.get("sessionId")))) {
                close(socket);
            }
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void expire() {
        Instant now = clock.instant();
        for (var socket : sockets.values()) {
            if (socket.getAttributes().get("accessExpiresAt") instanceof Instant expires && !expires.isAfter(now)) {
                close(socket);
            }
        }
    }

    @Scheduled(fixedDelay = 30_000)
    public void recheckRemoteRevocations() {
        for (var socket : sockets.values()) {
            if (socket.getAttributes().containsKey("accessExpiresAt")) isActive(socket.getId());
        }
    }

    @Override
    public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        var headers = message.getHeaders();
        if (SimpMessageHeaderAccessor.getMessageType(headers) != SimpMessageType.MESSAGE) return message;
        String id = SimpMessageHeaderAccessor.getSessionId(headers);
        return isActive(id) ? message : null;
    }

    public boolean isActive(String id) {
        WebSocketSession socket = id == null ? null : sockets.get(id);
        if (socket == null) return false;
        var attrs = socket.getAttributes();
        if (attrs.get("userId") instanceof Long userId && attrs.get("sessionId") instanceof String sessionId
                && attrs.get("accessTokenHash") instanceof String hash
                && attrs.get("accessExpiresAt") instanceof Instant expires && expires.isAfter(clock.instant())) {
            try {
                tokenSessions.requireActiveAccessHash(userId, sessionId, hash);
                return true;
            } catch (RuntimeException ex) {
                log.debug("Socket session unavailable for delivery, socketId={}", socket.getId());
            }
        }
        close(socket);
        return false;
    }

    private void close(WebSocketSession socket) {
        if (!sockets.remove(socket.getId(), socket)) return;
        events.publishEvent(new Closed(socket.getId()));
        try {
            socket.close(CloseStatus.POLICY_VIOLATION);
        } catch (IOException ex) {
            log.warn("Failed to close inactive socket, socketId={}", socket.getId(), ex);
        }
    }
}
