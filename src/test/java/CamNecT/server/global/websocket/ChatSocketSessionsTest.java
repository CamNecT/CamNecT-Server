package CamNecT.server.global.websocket;

import CamNecT.server.global.jwt.service.TokenSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.mockito.Mockito.*;

class ChatSocketSessionsTest {
    private final Instant now = Instant.parse("2026-10-01T00:00:00Z");
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ChatSocketSessions sockets = new ChatSocketSessions(mock(TokenSessionService.class),
            events, Clock.fixed(now, ZoneOffset.UTC));
    private final WebSocketHandler handler = sockets.decorate(mock(WebSocketHandler.class));

    @Test
    void logoutClosesOnlyItsOwnDevicesAndAccountRevocationClosesTheRest() throws Exception {
        WebSocketSession first = connect("one", "login-one", now.plusSeconds(60));
        WebSocketSession second = connect("two", "login-two", now.plusSeconds(60));
        sockets.onRevoke(new TokenSessionService.Revoked(1L, "login-one"));
        verify(first).close(CloseStatus.POLICY_VIOLATION);
        verify(second, never()).close(any());
        verify(events).publishEvent(new ChatSocketSessions.Closed("one"));

        sockets.onRevoke(new TokenSessionService.Revoked(1L, null));
        verify(second).close(CloseStatus.POLICY_VIOLATION);
        verify(events).publishEvent(new ChatSocketSessions.Closed("two"));
        verify(first, times(1)).close(any());
    }

    @Test
    void expiryClosesTheIdleDeviceAtTheTokenBoundary() throws Exception {
        WebSocketSession expired = connect("old", "login", now);
        WebSocketSession current = connect("new", "login", now.plusSeconds(1));
        sockets.expire();
        verify(expired).close(CloseStatus.POLICY_VIOLATION);
        verify(current, never()).close(any());
    }

    private WebSocketSession connect(String socketId, String loginId, Instant expires) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(socketId);
        when(socket.getAttributes()).thenReturn(Map.of("userId", 1L, "sessionId", loginId, "accessExpiresAt", expires));
        handler.afterConnectionEstablished(socket);
        return socket;
    }
}
