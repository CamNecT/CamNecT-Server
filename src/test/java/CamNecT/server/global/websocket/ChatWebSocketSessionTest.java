package CamNecT.server.global.websocket;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatWebSocketSessionTest {
    private static final TextMessage CONNECTED = new TextMessage("CONNECTED\n\n\0");
    private static final TextMessage ERROR = new TextMessage("ERROR\n\n{}\0");

    @Test
    void bufferedErrorIsTheLastFrameBeforeCloseDuringConcurrentWrites() throws Exception {
        var socket = new StalledSocket(10_000);
        var lateMessage = mock(TextMessage.class);
        var checked = new CountDownLatch(1);
        var enqueue = new CountDownLatch(1);
        when(lateMessage.getPayload()).thenAnswer(call -> {
            checked.countDown();
            await(enqueue);
            return "MESSAGE\n\nlate\0";
        });
        try (var workers = Executors.newFixedThreadPool(2)) {
            try {
                var first = workers.submit(() -> { socket.session.sendMessage(CONNECTED); return null; });
                await(socket.writing);
                var late = workers.submit(() -> { socket.session.sendMessage(lateMessage); return null; });
                await(checked);
                socket.session.sendMessage(ERROR);
                assertThat(socket.raw.getAttributes()).containsEntry(ChatWebSocketSession.PROTOCOL_CLOSING, true);
                socket.session.close(CloseStatus.PROTOCOL_ERROR);
                socket.session.close(CloseStatus.PROTOCOL_ERROR);
                verify(socket.raw, never()).close(any());
                enqueue.countDown();
                late.get(5, TimeUnit.SECONDS);
                socket.release.countDown();
                first.get(5, TimeUnit.SECONDS);
                await(socket.closed);
                assertThat(socket.events).containsExactly(CONNECTED, ERROR, CloseStatus.PROTOCOL_ERROR);
            } finally {
                enqueue.countDown();
                socket.release.countDown();
            }
        }
    }

    @Test
    void stalledSocketClosesAtSendDeadline() throws Exception {
        var socket = new StalledSocket(500);
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                var first = worker.submit(() -> { socket.session.sendMessage(CONNECTED); return null; });
                await(socket.writing);
                socket.session.sendMessage(ERROR);
                socket.session.close(CloseStatus.PROTOCOL_ERROR);
                await(socket.closed);
                socket.release.countDown();
                first.get(5, TimeUnit.SECONDS);
                assertThat(socket.events).containsExactly(CONNECTED, CloseStatus.SESSION_NOT_RELIABLE);
            } finally {
                socket.release.countDown();
            }
        }
    }

    @Test
    void terminalWriteHasADeadlineEvenWhenItIsTheFirstWrite() throws Exception {
        var socket = new StalledSocket(500, ERROR);
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                var writingError = worker.submit(() -> { socket.session.sendMessage(ERROR); return null; });
                await(socket.writing);
                await(socket.closed);
                socket.release.countDown();
                writingError.get(5, TimeUnit.SECONDS);
                socket.session.close(CloseStatus.PROTOCOL_ERROR);
                assertThat(socket.events).containsExactly(ERROR, CloseStatus.SESSION_NOT_RELIABLE);
                verify(socket.raw).close(any());
            } finally {
                socket.release.countDown();
            }
        }
    }

    @Test
    void revocationClosesImmediatelyEvenWithAnErrorQueued() throws Exception {
        var socket = new StalledSocket(10_000);
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                var first = worker.submit(() -> { socket.session.sendMessage(CONNECTED); return null; });
                await(socket.writing);
                socket.session.sendMessage(ERROR);
                socket.session.close(CloseStatus.POLICY_VIOLATION);
                verify(socket.raw).close(CloseStatus.POLICY_VIOLATION);
                socket.release.countDown();
                first.get(5, TimeUnit.SECONDS);
                assertThat(socket.events).containsExactly(CONNECTED, CloseStatus.POLICY_VIOLATION);
            } finally {
                socket.release.countDown();
            }
        }
    }

    @Test
    void errorTextInsideAMessageBodyDoesNotTerminateTheSession() throws Exception {
        var raw = mock(WebSocketSession.class);
        var session = new ChatWebSocketSession(raw, 10_000, 8192);
        var chat = new TextMessage("MESSAGE\n\nERROR\ntext\0");
        session.sendMessage(chat);
        session.sendMessage(CONNECTED);
        verify(raw).sendMessage(chat);
        verify(raw).sendMessage(CONNECTED);
        verify(raw, never()).close(any());
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private static final class StalledSocket {
        final WebSocketSession raw = mock(WebSocketSession.class);
        final ChatWebSocketSession session;
        final CountDownLatch writing = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final List<Object> events = new CopyOnWriteArrayList<>();

        private StalledSocket(int timeLimit) throws Exception {
            this(timeLimit, CONNECTED);
        }

        private StalledSocket(int timeLimit, TextMessage blocked) throws Exception {
            session = new ChatWebSocketSession(raw, timeLimit, 8192);
            when(raw.getAttributes()).thenReturn(new ConcurrentHashMap<>());
            doAnswer(call -> {
                Object message = call.getArgument(0);
                events.add(message);
                if (message == blocked) {
                    writing.countDown();
                    await(release);
                }
                return null;
            }).when(raw).sendMessage(any());
            doAnswer(call -> {
                events.add(call.getArgument(0));
                closed.countDown();
                return null;
            }).when(raw).close(any());
        }
    }
}
