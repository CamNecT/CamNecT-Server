package CamNecT.server.global.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
final class ChatWebSocketSession extends ConcurrentWebSocketSessionDecorator {

    static final String PROTOCOL_CLOSING = ChatWebSocketSession.class.getName() + ".closing";
    private final TerminalFrameTransport transport;

    ChatWebSocketSession(WebSocketSession session, int sendTimeLimit, int bufferSizeLimit) {
        this(new TerminalFrameTransport(session), sendTimeLimit, bufferSizeLimit);
    }

    private ChatWebSocketSession(TerminalFrameTransport transport, int sendTimeLimit, int bufferSizeLimit) {
        super(transport, sendTimeLimit, bufferSizeLimit);
        this.transport = transport;
    }

    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
        if (transport.errorQueued.get()) return;
        if (!isStompError(message)) {
            super.sendMessage(message);
            return;
        }
        if (!transport.errorQueued.compareAndSet(false, true)) return;
        getAttributes().put(PROTOCOL_CLOSING, true);

        // An active writer may own the buffer. Arm the close deadline before the ERROR write itself.
        long remaining = Math.max(0, getSendTimeLimit() - getTimeSinceSendStarted());
        transport.errorWritten.orTimeout(remaining, TimeUnit.MILLISECONDS).whenCompleteAsync((unused, failure) -> {
            try {
                transport.close(failure instanceof TimeoutException
                        ? CloseStatus.SESSION_NOT_RELIABLE : CloseStatus.PROTOCOL_ERROR);
            } catch (IOException ex) {
                log.debug("Failed to close WebSocket after STOMP error", ex);
            }
        }, Thread::startVirtualThread);
        try {
            super.sendMessage(message);
        } catch (IOException | RuntimeException ex) {
            transport.errorWritten.completeExceptionally(ex);
            throw ex;
        }
    }

    @Override
    public void close(CloseStatus status) throws IOException {
        // Spring requests this close immediately after enqueueing ERROR. Its write or deadline owns it.
        if (transport.errorQueued.get()) {
            if (!CloseStatus.PROTOCOL_ERROR.equals(status)) transport.close(status);
        } else {
            super.close(status);
        }
    }

    private static boolean isStompError(WebSocketMessage<?> message) {
        return message instanceof TextMessage text && text.getPayload().startsWith("ERROR\n");
    }

    private static final class TerminalFrameTransport extends WebSocketSessionDecorator {
        private final AtomicBoolean errorQueued = new AtomicBoolean();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final CompletableFuture<Void> errorWritten = new CompletableFuture<>();

        private TerminalFrameTransport(WebSocketSession delegate) {
            super(delegate);
        }

        @Override
        public void sendMessage(WebSocketMessage<?> message) throws IOException {
            // The enclosing Spring decorator serializes all writes to this transport.
            if (closing.get() || errorWritten.isDone()) return;
            try {
                super.sendMessage(message);
            } finally {
                if (isStompError(message)) errorWritten.complete(null);
            }
        }

        @Override
        public void close(CloseStatus status) throws IOException {
            if (closing.compareAndSet(false, true)) {
                try {
                    super.close(status);
                } finally {
                    errorWritten.complete(null);
                }
            }
        }
    }
}
