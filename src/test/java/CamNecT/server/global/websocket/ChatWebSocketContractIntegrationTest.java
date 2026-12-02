package CamNecT.server.global.websocket;

import CamNecT.server.domain.chat.dto.message.ChatReadRange;
import CamNecT.server.domain.chat.dto.message.ChatMessageAckResponseDto;
import CamNecT.server.domain.chat.dto.message.ChatMessageResponseDto;
import CamNecT.server.domain.chat.dto.message.ChatMessageSendRequestDto;
import CamNecT.server.domain.chat.dto.message.ChatSocketErrorResponse;
import CamNecT.server.domain.chat.model.Chat;
import CamNecT.server.domain.chat.model.ChatRequest;
import CamNecT.server.domain.chat.model.ChatRoom;
import CamNecT.server.domain.chat.repository.ChatRepository;
import CamNecT.server.domain.chat.repository.ChatRequestRepository;
import CamNecT.server.domain.chat.repository.ChatRoomRepository;
import CamNecT.server.domain.chat.service.ChatPresenceService;
import CamNecT.server.domain.users.model.UserRole;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.global.jwt.util.JwtUtil;
import CamNecT.server.global.jwt.service.TokenSessionService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChatWebSocketContractIntegrationTest {

    private static final long MESSAGE_TIMEOUT_SECONDS = 10;

    @LocalServerPort int port;
    @Autowired UserRepository userRepository;
    @Autowired ChatRequestRepository chatRequestRepository;
    @Autowired ChatRoomRepository chatRoomRepository;
    @Autowired ChatRepository chatRepository;
    @Autowired ChatPresenceService presenceService;
    @Autowired JwtUtil jwtUtil;
    @Autowired TokenSessionService tokenSessionService;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired TestRestTemplate http;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void roomDetailReturnsPreEntryBoundaryWhetherGetOrSubscribeReadsFirst(boolean subscribeFirst) throws Exception {
        Fixture fixture = createFixture();
        Long firstUnread = new TransactionTemplate(transactionManager).execute(status -> {
            ChatRoom room = chatRoomRepository.findByIdForUpdate(fixture.roomId()).orElseThrow();
            Users me = room.getRequester();
            Users other = room.getReceiver();
            Chat alreadyRead = Chat.createChat(room, other, me, "read", null);
            alreadyRead.markAsRead();
            chatRepository.save(alreadyRead);
            chatRepository.save(Chat.createChat(room, me, other, "outgoing", null));
            Chat first = chatRepository.save(Chat.createChat(room, other, me, "first unread", null));
            chatRepository.save(Chat.createChat(room, other, me, "last unread", null));
            return first.getId();
        });
        String login = UUID.randomUUID().toString();
        String token = jwtUtil.generateAccessToken(fixture.senderId(), UserRole.USER, login);
        tokenSessionService.create(fixture.senderId(), token,
                jwtUtil.generateRefreshToken(fixture.senderId(), UserRole.USER, login));
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        String path = "/api/chat/room/" + fixture.roomId();
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession session = null;
        try {
            if (!subscribeFirst) {
                JsonNode beforeSubscribe = http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class)
                        .getBody().required("data");
                assertThat(beforeSubscribe.required("firstUnreadMessageId").longValue()).isEqualTo(firstUnread);
            }
            StompHeaders connect = new StompHeaders();
            connect.add("Authorization", "Bearer " + token);
            session = client.connectAsync("ws://localhost:" + port + "/ws-stomp", new WebSocketHttpHeaders(),
                    connect, new StompSessionHandlerAdapter() {}).get(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            StompSession.Subscription subscription = session.subscribe("/sub/chat/room/" + fixture.roomId(),
                    new StompSessionHandlerAdapter() {});
            assertThat(awaitRoomPresence(fixture)).isTrue();
            assertThat(chatRepository.countByRoom_IdAndReceiver_UserIdAndIsReadFalse(
                    fixture.roomId(), fixture.senderId())).isEqualTo(subscribeFirst ? 2 : 0);

            JsonNode detail = http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class)
                    .getBody().required("data");
            assertThat(detail.required("firstUnreadMessageId").longValue()).isEqualTo(firstUnread);
            assertThat(detail.required("chatList").get(1).required("read").booleanValue()).isFalse();
            assertThat(detail.required("chatList").get(2).required("read").booleanValue()).isTrue();
            JsonNode again = http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class)
                    .getBody().required("data");
            assertThat(again.required("firstUnreadMessageId").longValue()).isEqualTo(firstUnread);

            subscription.unsubscribe();
            org.awaitility.Awaitility.await().atMost(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .until(() -> !presenceService.isPresent(fixture.roomId(), fixture.senderId()));
            JsonNode nextVisit = http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class)
                    .getBody().required("data");
            assertThat(nextVisit.required("firstUnreadMessageId").isNull()).isTrue();
        } finally {
            if (session != null && session.isConnected()) session.disconnect();
            client.stop();
        }
    }

    @Test
    void pagedRoomAndHistoryAreReadOnlyUntilClientConfirmsItsVisibleRange() {
        Fixture fixture = createFixture();
        Long message = new TransactionTemplate(transactionManager).execute(status -> {
            ChatRoom room = chatRoomRepository.findByIdForUpdate(fixture.roomId()).orElseThrow();
            return chatRepository.save(Chat.createChat(room, room.getReceiver(), room.getRequester(), "읽음 확인", null)).getId();
        });
        String login = UUID.randomUUID().toString();
        String token = jwtUtil.generateAccessToken(fixture.senderId(), UserRole.USER, login);
        tokenSessionService.create(fixture.senderId(), token, jwtUtil.generateRefreshToken(fixture.senderId(), UserRole.USER, login));
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        var get = new HttpEntity<>(headers);
        String path = "/api/chat/room/" + fixture.roomId();

        var page = http.exchange("/api/chat/rooms/page?limit=1", HttpMethod.GET, get, JsonNode.class).getBody().required("data");
        assertThat(page.required("chatRoomList").size()).isEqualTo(1);
        assertThat(page.required("totalUnreadCount").asLong()).isEqualTo(1);
        var detail = http.exchange(path + "?autoRead=false", HttpMethod.GET, get, JsonNode.class).getBody().required("data");
        assertThat(detail.required("firstUnreadMessageId").asLong()).isEqualTo(message);
        var history = http.exchange(path + "/messages?fromId=" + message, HttpMethod.GET, get, JsonNode.class).getBody().required("data");
        assertThat(history.required("messages").get(0).required("read").asBoolean()).isFalse();
        assertThat(http.exchange(path + "/messages?fromId=1&beforeId=2", HttpMethod.GET, get, JsonNode.class)
                .getStatusCode().value()).isEqualTo(400);
        var put = new HttpEntity<>(new ChatReadRange(message, message), headers);
        var ack = http.exchange(path + "/read", HttpMethod.PUT, put, JsonNode.class).getBody().required("data");
        assertThat(ack.required("updatedCount").asInt()).isEqualTo(1);
        assertThat(ack.required("firstUnreadMessageId").isNull()).isTrue();
        assertThat(chatRepository.countByRoom_IdAndReceiver_UserIdAndIsReadFalse(fixture.roomId(), fixture.senderId())).isZero();
    }

    @Test
    void websocketSendReturnsAckAndClosedRoomRetryKeepsIdempotentContract() throws Exception {
        Fixture fixture = createFixture();
        String sessionId = UUID.randomUUID().toString();
        String token = jwtUtil.generateAccessToken(fixture.senderId(), UserRole.USER, sessionId);
        String refreshToken = jwtUtil.generateRefreshToken(fixture.senderId(), UserRole.USER, sessionId);
        tokenSessionService.create(fixture.senderId(), token, refreshToken);

        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new MappingJackson2MessageConverter());

        StompSession session = null;
        try {
            StompHeaders connectHeaders = new StompHeaders();
            connectHeaders.add("Authorization", "Bearer " + token);
            session = client.connectAsync(
                    "ws://localhost:" + port + "/ws-stomp",
                    new WebSocketHttpHeaders(),
                    connectHeaders,
                    new StompSessionHandlerAdapter() {}
            ).get(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            BlockingQueue<ChatMessageAckResponseDto> ackQueue = new LinkedBlockingQueue<>();
            BlockingQueue<ChatSocketErrorResponse> errorQueue = new LinkedBlockingQueue<>();
            BlockingQueue<ChatMessageResponseDto> roomQueue = new LinkedBlockingQueue<>();

            subscribe(session, "/user/queue/chat-acks",
                    queueingHandler(ChatMessageAckResponseDto.class, ackQueue));
            subscribe(session, "/user/queue/chat-errors",
                    queueingHandler(ChatSocketErrorResponse.class, errorQueue));
            subscribe(session, "/sub/chat/room/" + fixture.roomId(),
                    queueingHandler(ChatMessageResponseDto.class, roomQueue));
            assertThat(awaitRoomPresence(fixture)).isTrue();

            String clientMessageId = UUID.randomUUID().toString();
            ChatMessageSendRequestDto request = new ChatMessageSendRequestDto(
                    fixture.roomId(), "websocket contract message", clientMessageId);

            session.send("/pub/chat/message", request);

            ChatMessageAckResponseDto firstAck = ackQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            ChatMessageResponseDto broadcast = roomQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(firstAck).isNotNull();
            assertThat(firstAck.duplicate()).isFalse();
            assertThat(firstAck.clientMessageId()).isEqualTo(clientMessageId);
            assertThat(broadcast).isNotNull();
            assertThat(broadcast.getMessageId()).isEqualTo(firstAck.messageId());
            assertThat(broadcast.getClientMessageId()).isEqualTo(clientMessageId);

            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    chatRoomRepository.findByIdForUpdate(fixture.roomId())
                            .orElseThrow()
                            .closeRoom()
            );

            session.send("/pub/chat/message", request);

            ChatMessageAckResponseDto duplicateAck = ackQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(duplicateAck).isNotNull();
            assertThat(duplicateAck.duplicate()).isTrue();
            assertThat(duplicateAck.messageId()).isEqualTo(firstAck.messageId());
            assertThat(roomQueue.poll(500, TimeUnit.MILLISECONDS)).isNull();
            assertThat(chatRepository.countByRoom_IdAndSender_UserIdAndClientMessageId(
                    fixture.roomId(), fixture.senderId(), clientMessageId)).isEqualTo(1L);

            String unseenClientMessageId = UUID.randomUUID().toString();
            session.send("/pub/chat/message",
                    new ChatMessageSendRequestDto(fixture.roomId(), "new message after close", unseenClientMessageId));

            ChatSocketErrorResponse closedError =
                    errorQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(closedError).isNotNull();
            assertThat(closedError.status()).isEqualTo(400);
            assertThat(closedError.code()).isEqualTo(48005);
            assertThat(closedError.operation()).isEqualTo("SEND_MESSAGE");
            assertThat(closedError.roomId()).isEqualTo(fixture.roomId());
            assertThat(closedError.clientMessageId()).isEqualTo(unseenClientMessageId);
            assertThat(chatRepository.countByRoom_IdAndSender_UserIdAndClientMessageId(
                    fixture.roomId(), fixture.senderId(), unseenClientMessageId)).isZero();

            String invalidClientMessageId = UUID.randomUUID().toString();
            session.send("/pub/chat/message",
                    new ChatMessageSendRequestDto(fixture.roomId(), "", invalidClientMessageId));

            ChatSocketErrorResponse validationError =
                    errorQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(validationError).isNotNull();
            assertThat(validationError.type()).isEqualTo("ERROR");
            assertThat(validationError.status()).isEqualTo(400);
            assertThat(validationError.code()).isEqualTo(48003);
            assertThat(validationError.operation()).isEqualTo("SEND_MESSAGE");
            assertThat(validationError.roomId()).isEqualTo(fixture.roomId());
            assertThat(validationError.clientMessageId()).isEqualTo(invalidClientMessageId);

            session.send("/pub/chat/message",
                    new ChatMessageSendRequestDto(fixture.roomId(), "valid content", "not-a-uuid"));

            ChatSocketErrorResponse idError = errorQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(idError).isNotNull();
            assertThat(idError.status()).isEqualTo(400);
            assertThat(idError.code()).isEqualTo(48006);
            assertThat(idError.operation()).isEqualTo("SEND_MESSAGE");
            assertThat(idError.roomId()).isEqualTo(fixture.roomId());
            assertThat(idError.clientMessageId()).isEqualTo("not-a-uuid");
        } finally {
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
            client.stop();
        }
    }

    @Test
    void rapidSequentialMessagesKeepStorageAndBroadcastOrder() throws Exception {
        Fixture fixture = createFixture();
        String sessionId = UUID.randomUUID().toString();
        String token = jwtUtil.generateAccessToken(fixture.senderId(), UserRole.USER, sessionId);
        String refreshToken = jwtUtil.generateRefreshToken(fixture.senderId(), UserRole.USER, sessionId);
        tokenSessionService.create(fixture.senderId(), token, refreshToken);

        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new MappingJackson2MessageConverter());

        StompSession session = null;
        try {
            StompHeaders connectHeaders = new StompHeaders();
            connectHeaders.add("Authorization", "Bearer " + token);
            session = client.connectAsync(
                    "ws://localhost:" + port + "/ws-stomp",
                    new WebSocketHttpHeaders(),
                    connectHeaders,
                    new StompSessionHandlerAdapter() {}
            ).get(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            BlockingQueue<ChatMessageAckResponseDto> ackQueue = new LinkedBlockingQueue<>();
            BlockingQueue<ChatMessageResponseDto> roomQueue = new LinkedBlockingQueue<>();
            subscribe(session, "/user/queue/chat-acks",
                    queueingHandler(ChatMessageAckResponseDto.class, ackQueue));
            subscribe(session, "/sub/chat/room/" + fixture.roomId(),
                    queueingHandler(ChatMessageResponseDto.class, roomQueue));
            assertThat(awaitRoomPresence(fixture)).isTrue();

            ChatMessageSendRequestDto first = new ChatMessageSendRequestDto(
                    fixture.roomId(), "rapid-message-A", UUID.randomUUID().toString());
            ChatMessageSendRequestDto second = new ChatMessageSendRequestDto(
                    fixture.roomId(), "rapid-message-B", UUID.randomUUID().toString());

            session.send("/pub/chat/message", first);
            session.send("/pub/chat/message", second);

            ChatMessageResponseDto firstBroadcast =
                    roomQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            ChatMessageResponseDto secondBroadcast =
                    roomQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(firstBroadcast).isNotNull();
            assertThat(secondBroadcast).isNotNull();
            assertThat(firstBroadcast.getMessage()).isEqualTo("rapid-message-A");
            assertThat(secondBroadcast.getMessage()).isEqualTo("rapid-message-B");
            assertThat(firstBroadcast.getMessageId()).isLessThan(secondBroadcast.getMessageId());

            assertThat(ackQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNotNull();
            assertThat(ackQueue.poll(MESSAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNotNull();

            List<CamNecT.server.domain.chat.model.Chat> stored = chatRepository
                    .findTop1000ByRoomId(fixture.roomId(), PageRequest.of(0, 10));
            assertThat(stored).hasSize(2);
            assertThat(stored.get(1).getContent()).isEqualTo("rapid-message-A");
            assertThat(stored.get(0).getContent()).isEqualTo("rapid-message-B");
        } finally {
            if (session != null && session.isConnected()) {
                session.disconnect();
            }
            client.stop();
        }
    }

    private void subscribe(
            StompSession session,
            String destination,
            StompFrameHandler handler
    ) {
        session.subscribe(destination, handler);
    }

    private boolean awaitRoomPresence(Fixture fixture) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(MESSAGE_TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (presenceService.isPresent(fixture.roomId(), fixture.senderId())) {
                return true;
            }
            Thread.sleep(25);
        }
        return false;
    }

    private <T> StompFrameHandler queueingHandler(Class<T> payloadType, BlockingQueue<T> queue) {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return payloadType;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                queue.add(payloadType.cast(payload));
            }
        };
    }

    private Fixture createFixture() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        return transaction.execute(status -> {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            Users sender = userRepository.save(Users.builder()
                    .username("ws-sender-" + suffix)
                    .passwordHash("password")
                    .name("sender")
                    .status(UserStatus.ACTIVE)
                    .build());
            Users receiver = userRepository.save(Users.builder()
                    .username("ws-receiver-" + suffix)
                    .passwordHash("password")
                    .name("receiver")
                    .status(UserStatus.ACTIVE)
                    .build());

            ChatRequest request = chatRequestRepository.save(ChatRequest.builder()
                    .requester(sender)
                    .receiver(receiver)
                    .requestInterest(List.of())
                    .content("request")
                    .type(ChatRequest.RequestType.COFFEE_CHAT)
                    .build());
            request.accept();

            ChatRoom room = chatRoomRepository.save(ChatRoom.createRoom(request, sender, receiver));
            return new Fixture(room.getId(), sender.getUserId());
        });
    }

    private record Fixture(Long roomId, Long senderId) {}
}
