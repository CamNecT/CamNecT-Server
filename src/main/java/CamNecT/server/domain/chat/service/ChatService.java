package CamNecT.server.domain.chat.service;

import CamNecT.server.global.tag.model.TagIds;
import CamNecT.server.domain.activity.model.recruitment.TeamRecruitment;
import CamNecT.server.domain.activity.repository.recruitment.TeamRecruitmentRepository;
import CamNecT.server.domain.activity.repository.recruitment.TeamApplicationRepository;
import CamNecT.server.domain.activity.model.enums.ApplicationStatus;
import CamNecT.server.domain.alumni.dto.ProfileCardDto;
import CamNecT.server.domain.chat.dto.message.ChatMessageAckResponseDto;
import CamNecT.server.domain.chat.dto.message.ChatMessageResponseDto;
import CamNecT.server.domain.chat.dto.message.ChatMessageSendRequestDto;
import CamNecT.server.domain.chat.dto.message.ChatReadEvent;
import CamNecT.server.domain.chat.dto.message.ChatMessagePage;
import CamNecT.server.domain.chat.dto.message.ChatReadRange;
import CamNecT.server.domain.chat.dto.message.ChatReadResult;
import CamNecT.server.domain.chat.event.ChatMessageCommittedEvent;
import CamNecT.server.domain.chat.event.ChatReadCommittedEvent;
import CamNecT.server.domain.chat.event.ChatRoomClosedCommittedEvent;
import CamNecT.server.domain.chat.dto.request.response.ChatRequestDetailDto;
import CamNecT.server.domain.chat.dto.request.response.ChatRequestListDetailDto;
import CamNecT.server.domain.chat.dto.request.response.ChatRequestListResponseDto;
import CamNecT.server.domain.chat.dto.room.ChatRoomListDetailDto;
import CamNecT.server.domain.chat.dto.room.ChatRoomWithDetailDto;
import CamNecT.server.domain.chat.dto.room.ChatRoomPage;
import CamNecT.server.domain.chat.model.Chat;
import CamNecT.server.domain.chat.model.ChatRequest;
import CamNecT.server.domain.chat.model.ChatRoom;
import CamNecT.server.domain.chat.repository.ChatRepository;
import CamNecT.server.domain.chat.repository.ChatRequestRepository;
import CamNecT.server.domain.chat.repository.ChatRoomRepository;
import CamNecT.server.domain.home.dto.HomeResponse;
import CamNecT.server.domain.profile.dto.ProfileGlobalDto;
import CamNecT.server.domain.users.model.UserProfile;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.report.service.UserReportPenaltyService;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserProfileRepository;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.domain.users.repository.UserTagMapRepository;
import CamNecT.server.global.common.auth.AccountAccessGuard;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.ErrorCode;
import CamNecT.server.global.common.response.errorcode.bydomains.AuthErrorCode;
import CamNecT.server.global.common.response.errorcode.bydomains.CoffeeChatErrorCode;
import CamNecT.server.domain.profile.components.majors.model.Majors;
import CamNecT.server.global.notification.event.*;
import CamNecT.server.global.notification.event.CoffeeChatAcceptedEvent;
import CamNecT.server.global.notification.event.CoffeeChatRequestedEvent;
import CamNecT.server.global.notification.event.NewChatMessageEvent;
import CamNecT.server.global.notification.event.TeamRecruitAcceptedEvent;
import CamNecT.server.global.point.service.PointService;
import CamNecT.server.global.storage.service.PublicUrlIssuer;
import CamNecT.server.global.tag.model.Tag;
import CamNecT.server.domain.profile.components.majors.repository.MajorRepository;
import CamNecT.server.global.tag.repository.TagRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Isolation;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ChatService {

    private static final String COFFEE_CHAT_REQUEST_TITLE = "커피챗 요청";
    private static final String DELETED_RECRUITMENT_TITLE = "삭제된 모집 공고입니다.";

    @Value("${app.point.reward.coffee-chat-accepted:500}")
    private int rewardCoffeeChatAccepted;

    private final UserRepository userRepository;
    private final ChatRepository chatRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatRequestRepository chatRequestRepository;
    private final TagRepository tagRepository;
    private final UserProfileRepository userProfileRepository;
    private final UserTagMapRepository userTagMapRepository;
    private final MajorRepository majorRepository;
    private final TeamRecruitmentRepository recruitmentRepository;
    private final TeamApplicationRepository teamApplications;

    private final PublicUrlIssuer publicUrlIssuer;
    private final ApplicationEventPublisher eventPublisher;
    private final ChatPresenceService presenceService;
    private final PointService pointService;
    private final AccountAccessGuard accountAccessGuard;
    private final UserReportPenaltyService penalties;

    /*
      1. 커피챗 요청 보내기
      Requester -> Receiver임.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long sendCoffeeChatRequest(Long requesterId, Long receiverId, List<Long> tagIds, String content) {
        if (requesterId == null) {
            throw new CustomException(AuthErrorCode.INVALID_TOKEN);
        }
        if (receiverId == null) {
            throw new CustomException(CoffeeChatErrorCode.RECEIVER_NOT_FOUND);
        }
        if (!StringUtils.hasText(content)) {
            throw new CustomException(CoffeeChatErrorCode.INVALID_CHAT_CONTENT);
        }
        if (Objects.equals(requesterId, receiverId)) {
            throw new CustomException(CoffeeChatErrorCode.SELF_REQUEST_NOT_ALLOWED);
        }

        Users requester;
        Users receiver;
        if (requesterId < receiverId) {
            requester = accountAccessGuard.requireAccessibleForUpdate(requesterId);
            receiver = userRepository.findByIdForUpdate(receiverId)
                    .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.RECEIVER_NOT_FOUND));
        } else {
            Optional<Users> lockedReceiver = userRepository.findByIdForUpdate(receiverId);
            requester = accountAccessGuard.requireAccessibleForUpdate(requesterId);
            receiver = lockedReceiver
                    .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.RECEIVER_NOT_FOUND));
        }

        if (chatRequestRepository.existsByRequester_UserIdAndReceiver_UserIdAndStatusAndType(
                requesterId, receiverId, ChatRequest.RequestStatus.WAITING, ChatRequest.RequestType.COFFEE_CHAT)
                || chatRequestRepository.existsByRequester_UserIdAndReceiver_UserIdAndStatusAndType(
                receiverId, requesterId, ChatRequest.RequestStatus.WAITING, ChatRequest.RequestType.COFFEE_CHAT)
        ) {
            throw new CustomException(CoffeeChatErrorCode.DUPLICATE_REQUEST);
        }

        if (chatRequestRepository.existsByRequester_UserIdAndReceiver_UserIdAndStatusAndType(
                requesterId, receiverId, ChatRequest.RequestStatus.ACCEPTED, ChatRequest.RequestType.COFFEE_CHAT)
                || chatRequestRepository.existsByRequester_UserIdAndReceiver_UserIdAndStatusAndType(
                receiverId, requesterId, ChatRequest.RequestStatus.ACCEPTED, ChatRequest.RequestType.COFFEE_CHAT)) {
            throw new CustomException(CoffeeChatErrorCode.CHATROOM_ALREADY_EXISTS);
        }

        if (chatRequestRepository.existsByRequester_UserIdAndReceiver_UserIdAndTypeAndCreatedAtAfter(
                requesterId, receiverId, ChatRequest.RequestType.COFFEE_CHAT, LocalDateTime.now().minusDays(1))) {
            throw new CustomException(CoffeeChatErrorCode.REQUEST_COOLDOWN);
        }

        boolean isOpen = userProfileRepository.existsByUserIdAndOpenToCoffeeChatTrue(receiverId);
        if (!isOpen) {
            throw new CustomException(CoffeeChatErrorCode.RECEIVER_COFFEECHAT_DISABLED);
        }


        List<Long> normalizedTagIds = TagIds.distinctCanonicalIds(tagIds);

        List<Tag> tags = tagRepository.findActiveWithActiveCategory(normalizedTagIds);
        if (tags.size() != normalizedTagIds.size()) {
            throw new CustomException(CoffeeChatErrorCode.TAG_NOT_FOUND);
        }

        ChatRequest request = ChatRequest.builder()
                .requester(requester)
                .receiver(receiver)
                .type(ChatRequest.RequestType.COFFEE_CHAT)
                .requestInterest(tags)
                .content(content)
                .build();

        Long requestId = chatRequestRepository.save(request).getId();

        log.info("[coffeechat] txActive(beforePublish)={}, requestId={}",
                TransactionSynchronizationManager.isActualTransactionActive(), requestId);

        eventPublisher.publishEvent(new CoffeeChatRequestedEvent(
                receiverId,
                requesterId,
                requestId
        ));

        log.info("[coffeechat] published event. txActive(afterPublish)={}",
                TransactionSynchronizationManager.isActualTransactionActive());

        return requestId;
    }


    /*
      2. 요청 수락/거절 처리
      Receiver가 수락(ACCEPTED)하면 -> 채팅방(ChatRoom)이 생성
     */
    @Transactional
    public void respondToRequest(Long requestId, Long userId, boolean isAccepted) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        ChatRequest request = chatRequestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.REQUEST_NOT_FOUND));

        // 본인 요청인지 검증
        if (!request.getReceiver().getUserId().equals(userId))
            throw new CustomException(CoffeeChatErrorCode.REQUEST_ACCESS_DENIED);

        if (request.getStatus() == ChatRequest.RequestStatus.ACCEPTED && isAccepted) {
            return;
        }
        if (request.getStatus() == ChatRequest.RequestStatus.REJECTED && !isAccepted) {
            return;
        }
        if (request.getStatus() != ChatRequest.RequestStatus.WAITING) {
            throw new CustomException(CoffeeChatErrorCode.REQUEST_ALREADY_PROCESSED);
        }

        if (request.getType() == ChatRequest.RequestType.TEAM_RECRUIT) {
            teamApplications.decideForRequests(List.of(requestId), isAccepted ? ApplicationStatus.APPROVED : ApplicationStatus.REJECTED);
        }
        if (isAccepted) {
            request.accept();
            Long roomId = createChatRoom(request);
            rewardCoffeeChatAcceptedPoint(request);
            publishAcceptedNotification(request, roomId);
        } else {
            request.reject();
        }
    }

    @Transactional(readOnly = true)
    public ChatRequestDetailDto getChatRequestDetail(Long requestId, Long userId) {
        requireAuthenticatedUser(userId);
        ChatRequest request = chatRequestRepository.findById(requestId)
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.REQUEST_NOT_FOUND));

        if (!request.getReceiver().getUserId().equals(userId) && !request.getRequester().getUserId().equals(userId)) {
            throw new CustomException(CoffeeChatErrorCode.REQUEST_ACCESS_DENIED);
        }

        String title = resolveRequestTitle(request);

        boolean isReceiver = request.getReceiver().getUserId().equals(userId);
        Users me = isReceiver ? request.getReceiver() : request.getRequester();
        Users opponent = isReceiver ? request.getRequester() : request.getReceiver();

        UserProfile opProfile = userProfileRepository.findByUserId(opponent.getUserId())
                .orElse(null);

        String majorName = "전공 미입력";
        String studentNo = "학번 미입력";
        String profileImgUrl = resolveProfileImageUrl(opProfile, opponent);
        if (opProfile != null) {
            if (opProfile.getMajorId() != null) {
                majorName = majorRepository.findById(opProfile.getMajorId())
                        .map(Majors::getMajorNameKor)
                        .orElse("알 수 없는 전공");
            }
            studentNo = opProfile.getStudentNo();
        }

        List<String> opTagNames = userTagMapRepository.findAllTagsByUserId(opponent.getUserId())
                .stream()
                .map(Tag::getName)
                .toList();

        return ChatRequestDetailDto.from(me, opponent, request, majorName, studentNo, opTagNames, profileImgUrl, title);
    }

    @Transactional(readOnly = true)
    public ChatRequestListResponseDto getChatRequestList(Long userId, ChatRequest.RequestType type) {
        requireAuthenticatedUser(userId);
        List<ChatRequest> requests = chatRequestRepository.findRequestsWithRequester(
                userId, type, ChatRequest.RequestStatus.WAITING);

        if (requests.isEmpty()) {
            return new ChatRequestListResponseDto(List.of());
        }

        Set<Long> recruitmentIds = requests.stream()
                .map(ChatRequest::getRecruitmentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<Long, String> recruitmentTitleMap = recruitmentIds.isEmpty() ? new HashMap<>() :
                recruitmentRepository.findAllById(recruitmentIds).stream()
                        .collect(Collectors.toMap(TeamRecruitment::getRecruitId, TeamRecruitment::getTitle));

        List<Long> opponentIds = requests.stream()
                .map(req -> req.getRequester().getUserId())
                .distinct()
                .toList();

        Map<Long, ProfileGlobalDto> globalMap = userProfileRepository.findGlobalsByUserIdIn(opponentIds).stream()
                .collect(Collectors.toMap(ProfileGlobalDto::userId, it -> it));

        Map<Long, UserProfile> profileMap = userProfileRepository.findAllByUserIdIn(opponentIds).stream()
                .collect(Collectors.toMap(UserProfile::getUserId, p -> p));

        List<ChatRequestListDetailDto> dtoList = requests.stream()
                .map(request -> {
                    Users opponent = request.getRequester();
                    ProfileGlobalDto g = globalMap.get(opponent.getUserId());
                    UserProfile opProfile = profileMap.get(opponent.getUserId());

                    String majorName = "전공 미입력";
                    if (g != null && StringUtils.hasText(g.majorName())) {
                        majorName = g.majorName();
                    }

                    String profileImgUrl = resolveProfileImageUrl(
                            g == null ? null : g.profileImageKey(),
                            request.getRequester()
                    );

                    String title = resolveRequestTitle(request, recruitmentTitleMap);

                    return ChatRequestListDetailDto.from(
                            opponent,
                            opProfile,
                            request,
                            majorName,
                            profileImgUrl,
                            title
                    );
                })
                .toList();

        return new ChatRequestListResponseDto(dtoList);
    }

    /*
     2-1. 채팅방 생성 (수락 시 자동 호출)
     */
    private Long createChatRoom(ChatRequest request) {
        // respondToRequest가 request X-lock을 보유하므로 같은 요청의 방 생성은 직렬화된다.
        Optional<ChatRoom> existing = chatRoomRepository.findByRequest_Id(request.getId());
        if (existing.isPresent()) return existing.get().getId();

        ChatRoom chatRoom = ChatRoom.createRoom(request, request.getRequester(), request.getReceiver());
        ChatRoom saved = chatRoomRepository.save(chatRoom);
        return saved.getId();
    }

    @Transactional
    public List<ChatMessageResponseDto> getChatHistory(Long roomId, Long userId) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        chatRoomRepository.findByUserIdWithDetails(roomId, userId)
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND));

        var boundary = chatRepository.findUnreadBoundary(roomId, userId).orElse(null);
        return loadEntryHistory(roomId, userId, boundary, true);
    }


    @Transactional(readOnly = true)
    public ChatMessagePage getMessagePage(Long roomId, Long userId, Long beforeId, Long fromId, int limit) {
        if ((beforeId != null && fromId != null) || limit < 1 || limit > 100) {
            throw new CustomException(ErrorCode.BAD_REQUEST);
        }
        accountAccessGuard.requireAccessibleSnapshot(userId);
        if (!chatRoomRepository.existsAccessibleByUserId(roomId, userId)) {
            throw new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND);
        }

        var pageable = PageRequest.of(0, limit + 1);
        List<Chat> rows = fromId == null ? chatRepository.findBefore(roomId, beforeId, pageable)
                : chatRepository.findFrom(roomId, fromId, pageable);
        boolean hasMore = rows.size() > limit;
        var items = (hasMore ? rows.subList(0, limit) : rows).stream().sorted(Comparator.comparing(Chat::getId))
                .map(ChatMessageResponseDto::toDto).toList();
        Long nextBeforeId = hasMore && fromId == null ? items.getFirst().getMessageId() : null;
        Long nextFromId = hasMore && fromId != null ? rows.get(limit).getId() : null;
        return new ChatMessagePage(items, hasMore, nextBeforeId, nextFromId);
    }

    @Transactional
    public ChatRoomWithDetailDto getRoomWithDetails(Long roomId, Long userId) {
        return getRoomWithDetails(roomId, userId, true);
    }

    @Transactional
    public ChatRoomWithDetailDto getRoomWithDetails(Long roomId, Long userId, boolean autoRead) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        ChatRoom room = chatRoomRepository.findByUserIdWithDetails(roomId, userId)
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND));

        Users me = (room.getRequester().getUserId().equals(userId)) ? room.getRequester() : room.getReceiver();
        Users opponent = (room.getRequester().getUserId().equals(userId)) ? room.getReceiver() : room.getRequester();

        UserProfile opProfile = userProfileRepository.findByUserId(opponent.getUserId()).orElse(null);
        String majorName = "전공 미입력";
        String profileImgUrl = null;

        if (opProfile != null) {
            if (opProfile.getMajorId() != null) {
                majorName = majorRepository.findById(opProfile.getMajorId())
                        .map(Majors::getMajorNameKor)
                        .orElse("알 수 없는 전공");
            }
        }
        profileImgUrl = resolveProfileImageUrl(opProfile, opponent);

        List<String> tagNames = userTagMapRepository.findAllTagsByUserId(opponent.getUserId())
                .stream()
                .map(Tag::getName)
                .toList();

        var boundary = chatRepository.findUnreadBoundary(roomId, userId).orElse(null);
        Long firstUnreadMessageId = boundary == null ? null : boundary.getFirstId();
        List<ChatMessageResponseDto> chatHistory = loadEntryHistory(roomId, userId, boundary, autoRead);

        String title = resolveRequestTitle(room.getRequest());

        return ChatRoomWithDetailDto.from(room, me, opponent, opProfile, majorName, tagNames, chatHistory,
                title, profileImgUrl, firstUnreadMessageId);
    }


    public List<ChatRoomListDetailDto> getChatRoomList(Long userId, ChatRequest.RequestType type) {
        Users me = requireAuthenticatedUser(userId);

        List<ChatRoom> myRooms;

        if (type == null) {
            // 전체 조회
            myRooms = chatRoomRepository.findAllByUserIdWithBasicInfo(userId);
        } else {
            // 타입별 조회
            myRooms = chatRoomRepository.findAllByUserIdAndType(userId, type);
        }

        return describeRooms(userId, me, myRooms);
    }

    @Transactional(readOnly = true)
    public ChatRoomPage getRoomPage(Long userId, ChatRequest.RequestType type, LocalDateTime cursorTime,
                                    Long cursorRoomId, int limit) {
        if ((cursorTime == null) != (cursorRoomId == null) || limit < 1 || limit > 100) {
            throw new CustomException(ErrorCode.BAD_REQUEST);
        }
        Users me = accountAccessGuard.requireAccessible(userId);
        List<ChatRoom> rows = chatRoomRepository.findVisiblePage(userId, type, cursorTime, cursorRoomId, PageRequest.of(0, limit + 1));
        boolean hasMore = rows.size() > limit;
        List<ChatRoom> page = hasMore ? rows.subList(0, limit) : rows;
        ChatRoom last = hasMore ? page.getLast() : null;
        LocalDateTime nextTime = last == null ? null : Objects.requireNonNullElse(last.getLastMessageAt(), last.getCreatedAt());
        return new ChatRoomPage(describeRooms(userId, me, page), chatRepository.countVisibleUnreadByType(userId, type),
                chatRequestRepository.existsReceivedPending(userId, ChatRequest.RequestStatus.WAITING, type),
                nextTime, last == null ? null : last.getId());
    }

    private List<ChatRoomListDetailDto> describeRooms(Long userId, Users me, List<ChatRoom> myRooms) {
        if (myRooms.isEmpty()) {
            return List.of();
        }

        List<Long> opponentIds = myRooms.stream()
                .map(room -> {
                    Users opponent = room.getRequester().getUserId().equals(userId)
                            ? room.getReceiver() : room.getRequester();
                    return opponent.getUserId();
                })
                .distinct()
                .toList();

        Map<Long, UserProfile> profileMap = userProfileRepository.findAllByUserIdInWithUser(opponentIds)
                .stream()
                .collect(Collectors.toMap(UserProfile::getUserId, p -> p));
        Map<Long, String> majorNames = loadMajorNames(profileMap.values());

        // 안 읽은 개수 조회
        Map<Long, Long> unreadCounts = chatRepository.countUnreadMessagesByRooms(myRooms, userId)
                .stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));

        Map<Long, String> lastMessageMap = chatRepository.findLastMessagesByRooms(myRooms)
                .stream()
                .collect(Collectors.toMap(
                        row -> (Long) row[0],  // RoomId
                        row -> (String) row[1] // Message
                ));

        return myRooms.stream()
                .map(room -> {
                    Users opponent = room.getRequester().getUserId().equals(userId)
                            ? room.getReceiver() : room.getRequester();

                    UserProfile opProfile = profileMap.get(opponent.getUserId());

                    String majorName = "전공 미입력";
                    String studentNo = "";
                    String profileImgUrl = resolveProfileImageUrl(opProfile, opProfile != null ? opProfile.getUser() : null);

                    if (opProfile != null) {
                        studentNo = (opProfile.getStudentNo() != null) ? opProfile.getStudentNo() : "미입력";
                        if (opProfile.getMajorId() != null) {
                            majorName = majorNames.getOrDefault(opProfile.getMajorId(), "알 수 없는 전공");
                        }

                    }

                    Long count = unreadCounts.getOrDefault(room.getId(), 0L);
                    String lastMessage = lastMessageMap.getOrDefault(room.getId(), "대화 내용이 없습니다.");

                    return ChatRoomListDetailDto.of(room, me, count, majorName, studentNo, lastMessage, profileImgUrl);
                })
                .toList();
    }


    @Transactional
    public Long firstUnreadForSubscription(Long roomId, Users reader) {
        if (reader == null || reader.getUserId() == null) throw new CustomException(CoffeeChatErrorCode.CHATROOM_ACCESS_DENIED);
        requireReadableRoom(roomId, reader.getUserId());
        return chatRepository.findUnreadBoundary(roomId, reader.getUserId()).map(ChatRepository.UnreadBoundary::getFirstId).orElse(null);
    }

    private void requireReadableRoom(Long roomId, Long userId) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        if (!chatRoomRepository.existsAccessibleByUserId(roomId, userId)) {
            throw new CustomException(CoffeeChatErrorCode.CHATROOM_ACCESS_DENIED);
        }
    }

    private List<ChatMessageResponseDto> loadEntryHistory(Long roomId, Long userId, ChatRepository.UnreadBoundary boundary, boolean autoRead) {
        var rows = chatRepository.findTop1000ByRoomId(roomId, PageRequest.of(0, 1000)).stream()
                .sorted(Comparator.comparing(Chat::getId)).toList();
        var at = LocalDateTime.now();
        if (!autoRead || rows.isEmpty() || boundary == null || boundary.getFirstId() < rows.getFirst().getId()
                || boundary.getLastId() > rows.getLast().getId()) {
            return rows.stream().map(ChatMessageResponseDto::toDto).toList();
        }
        applyReadRange(roomId, userId, boundary.getFirstId(), boundary.getLastId(), at);
        return rows.stream().map(message -> {
            boolean newlyRead = !message.isRead() && message.getReceiver().getUserId().equals(userId)
                    && message.getId() >= boundary.getFirstId() && message.getId() <= boundary.getLastId();
            return ChatMessageResponseDto.toDto(message, newlyRead ? at : null);
        }).toList();
    }

    @Transactional
    public ChatReadResult acknowledgeMessages(Long roomId, Long userId, ChatReadRange range) {
        requireReadableRoom(roomId, userId);
        long first = range.firstMessageId();
        long last = range.lastMessageId();
        if (first > last || !chatRepository.existsByRoom_IdAndId(roomId, first)
                || (first != last && !chatRepository.existsByRoom_IdAndId(roomId, last))) {
            throw new CustomException(ErrorCode.BAD_REQUEST);
        }
        var boundary = chatRepository.findUnreadBoundary(roomId, userId).orElse(null);
        if (boundary == null) return new ChatReadResult(0, null);
        if (boundary.getFirstId() < first || boundary.getFirstId() > last) return new ChatReadResult(0, boundary.getFirstId());

        long through = boundary.getLastId() <= last ? boundary.getLastId()
                : chatRepository.lastUnreadThrough(roomId, userId, last).orElseThrow();
        int changed = applyReadRange(roomId, userId, boundary.getFirstId(), through, LocalDateTime.now());
        Long next = chatRepository.findUnreadBoundary(roomId, userId).map(ChatRepository.UnreadBoundary::getFirstId).orElse(null);
        return new ChatReadResult(changed, next);
    }

    private int applyReadRange(Long roomId, Long readerId, long first, long last, LocalDateTime at) {
        int changed = chatRepository.markUnreadRange(roomId, readerId, first, last, at);
        if (changed > 0) {
            eventPublisher.publishEvent(new ChatReadCommittedEvent(ChatReadEvent.of(roomId, last, at.toString()), readerId));
        }
        return changed;
    }

    @Transactional
    public ChatMessageAckResponseDto sendMessage(Long senderId, ChatMessageSendRequestDto request) {
        if (request == null
                || request.roomId() == null
                || !StringUtils.hasText(request.content())
                || request.content().length() > ChatMessageSendRequestDto.MAX_CONTENT_LENGTH) {
            throw new CustomException(CoffeeChatErrorCode.INVALID_CHAT_CONTENT);
        }
        log.info("[CHAT-SEND] === 메세지 전송 시작 === RoomID: {}, SenderID: {}", request.roomId(), senderId);

        Users sender = accountAccessGuard.requireAccessibleForUpdate(senderId);

        //예외처리
        ChatRoom room = chatRoomRepository.findByIdForUpdate(request.roomId())
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND));

        //보내는 사람과 받는 사람 분류
        boolean isRequester = Objects.equals(room.getRequester().getUserId(), sender.getUserId());
        boolean isReceiver = Objects.equals(room.getReceiver().getUserId(), sender.getUserId());
        if (!isRequester && !isReceiver) {
            throw new CustomException(CoffeeChatErrorCode.CHATROOM_ACCESS_DENIED);
        }

        Users receiver = isRequester
                ? room.getReceiver()
                : room.getRequester();
        log.info("👤 Sender: {} -> Receiver: {}", sender.getUserId(), receiver.getUserId());

        String clientMessageId = normalizeClientMessageId(request.clientMessageId());
        Optional<Chat> existingMessage = chatRepository.findByClientMessageId(
                room.getId(), sender.getUserId(), clientMessageId);
        if (existingMessage.isPresent()) {
            Chat existing = existingMessage.get();
            if (!Objects.equals(existing.getContent(), request.content())) {
                throw new CustomException(CoffeeChatErrorCode.IDEMPOTENCY_KEY_REUSED);
            }

            log.info("[CHAT-SEND] 멱등 재요청 감지. roomId={}, senderId={}, clientMessageId={}, messageId={}",
                    room.getId(), sender.getUserId(), clientMessageId, existing.getId());
            return ChatMessageAckResponseDto.from(ChatMessageResponseDto.toDto(existing), true);
        }

        if (room.getStatus() == ChatRoom.RoomStatus.CLOSE) {
            log.error("❌ [CHAT-ERROR] 이미 종료된 채팅방입니다. RoomID: {}", request.roomId());
            throw new CustomException(CoffeeChatErrorCode.COFFEE_CHAT_CLOSED);
        }

        boolean receiverPresent = presenceService.isPresent(room.getId(), receiver.getUserId());
        log.info("👀 상대방(receiver) 접속 여부: {}", receiverPresent);

        Chat chat = Chat.createChat(room, sender, receiver, request.content(), clientMessageId);

        chatRepository.save(chat);
        room.updateLastMessageTime();
        log.info("💾 메시지 DB 저장 완료 (ChatID: {})", chat.getId());

        /// 상대방 부대중일때 알림 발송(도메인에서 알림구현)
        if (!receiverPresent) {
            eventPublisher.publishEvent(new NewChatMessageEvent(
                    receiver.getUserId(), // 받는 사람
                    sender.getUserId(),   // 보낸 사람
                    room.getId(),         // 채팅방 ID
                    chat.getContent()     // 메시지 내용 (Event 내부에서 길이 조절됨)
            ));
            log.info("🔔 상대방 부재중 - 알림 이벤트(EventPublisher) 발행");
        }

        ChatMessageResponseDto response = ChatMessageResponseDto.toDto(chat);
        eventPublisher.publishEvent(new ChatMessageCommittedEvent(
                response,
                sender.getUserId(),
                receiver.getUserId(),
                chat.getContent(),
                chat.getCreatedAt().toString()
        ));

        return ChatMessageAckResponseDto.from(response, false);
    }

    @Transactional(readOnly = true)
    public HomeResponse.CoffeeChatSection getHomeInbox(Long userId, int limit) {

        HomeRequestInbox inbox = getHomeRequestInbox(
                userId, ChatRequest.RequestType.COFFEE_CHAT, limit
        );
        if (inbox.pendingCount() == 0) return HomeResponse.CoffeeChatSection.empty();
        if (inbox.requests().isEmpty()) {
            return new HomeResponse.CoffeeChatSection(inbox.pendingCount(), List.of());
        }

        List<Long> senderIds = inbox.requests().stream()
                .map(cr -> cr.getRequester().getUserId())
                .distinct().toList();

        Map<Long, ProfileGlobalDto> globalMap =
                userProfileRepository.findGlobalsByUserIdIn(senderIds).stream()
                        .collect(Collectors.toMap(ProfileGlobalDto::userId, it -> it));

        List<HomeResponse.CoffeeChatSection.CoffeeChatPreview> previews = inbox.requests().stream()
                .map(cr -> {
                    Users sender = cr.getRequester();
                    ProfileGlobalDto profile = globalMap.get(sender.getUserId());

                    String majorName = profile != null ? profile.majorName() : null;
                    String studentNo = profile != null && StringUtils.hasText(profile.studentNo())
                            ? profile.studentNo()
                            : null;

                    return new HomeResponse.CoffeeChatSection.CoffeeChatPreview(
                            cr.getId(),
                            sender.getUserId(),
                            sender.getName(),
                            majorName,
                            studentNo
                    );
                })
                .toList();

        return new HomeResponse.CoffeeChatSection(inbox.pendingCount(), previews);
    }

    @Transactional(readOnly = true)
    public HomeResponse.RecruitmentSection getHomeRecruitmentInbox(Long userId, int limit) {

        HomeRequestInbox inbox = getHomeRequestInbox(
                userId, ChatRequest.RequestType.TEAM_RECRUIT, limit
        );
        if (inbox.pendingCount() == 0) return HomeResponse.RecruitmentSection.empty();
        if (inbox.requests().isEmpty()) {
            return new HomeResponse.RecruitmentSection(inbox.pendingCount(), List.of());
        }

        List<Long> senderIds = inbox.requests().stream()
                .map(cr -> cr.getRequester().getUserId())
                .distinct().toList();

        Map<Long, UserProfile> profileMap = userProfileRepository.findAllByUserIdInWithUser(senderIds).stream()
                .collect(Collectors.toMap(UserProfile::getUserId, profile -> profile));

        Map<Long, String> majorNameMap = loadMajorNames(profileMap.values());

        Map<Long, List<String>> tagMap = userTagMapRepository.findTagNamesWithUserIdByUserIdIn(senderIds).stream()
                .collect(Collectors.groupingBy(
                        row -> (Long) row[0],
                        Collectors.mapping(row -> (String) row[1], Collectors.toList())
                ));

        List<HomeResponse.RecruitmentSection.RecruitmentPreview> previews = inbox.requests().stream()
                .map(request -> {
                    Long senderId = request.getRequester().getUserId();
                    UserProfile profile = profileMap.get(senderId);
                    if (profile == null || profile.getUser() == null) return null;

                    String profileImageUrl = resolveProfileImageUrl(profile, profile.getUser());

                    return new HomeResponse.RecruitmentSection.RecruitmentPreview(
                            senderId,
                            profile.getUser().getName(),
                            majorNameMap.get(profile.getMajorId()),
                            ProfileCardDto.createCard(profile, profileImageUrl),
                            tagMap.getOrDefault(senderId, List.of()),
                            request.getId()
                    );
                })
                .filter(Objects::nonNull)
                .toList();

        return new HomeResponse.RecruitmentSection(inbox.pendingCount(), previews);
    }

    private Map<Long, String> loadMajorNames(Collection<UserProfile> profiles) {
        List<Long> ids = profiles.stream().map(UserProfile::getMajorId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Collections.emptyMap();
        return majorRepository.findAllById(ids).stream().collect(Collectors.toMap(Majors::getMajorId, Majors::getMajorNameKor));
    }

    private HomeRequestInbox getHomeRequestInbox(Long userId, ChatRequest.RequestType type, int limit) {
        long pendingCount = chatRequestRepository.countByReceiver_UserIdAndTypeAndStatus(
                userId, type, ChatRequest.RequestStatus.WAITING
        );
        if (pendingCount == 0) return HomeRequestInbox.empty();

        List<ChatRequest> latest = chatRequestRepository.findLatestReceivedRequestsByType(
                userId, type, ChatRequest.RequestStatus.WAITING, PageRequest.of(0, limit)
        );
        if (latest.isEmpty()) return new HomeRequestInbox(pendingCount, List.of());

        return new HomeRequestInbox(pendingCount, latest);
    }

    private record HomeRequestInbox(long pendingCount, List<ChatRequest> requests) {
        private static HomeRequestInbox empty() {
            return new HomeRequestInbox(0, List.of());
        }
    }

    private String resolveProfileImageUrl(UserProfile profile, Users user) {
        return resolveProfileImageUrl(profile == null ? null : profile.getProfileImageKey(), user);
    }

    private String resolveProfileImageUrl(String profileImageKey, Users user) {
        if (user != null && user.getStatus() == UserStatus.WITHDRAWN) {
            return null;
        }
        if (StringUtils.hasText(profileImageKey)) {
            String issuedUrl = publicUrlIssuer.issuePublicUrl(profileImageKey);
            if (StringUtils.hasText(issuedUrl)) {
                return issuedUrl;
            }
        }
        return null;
    }

    private void rejectPendingRequests(List<ChatRequest> requests) {
        List<Long> teamIds = requests.stream().filter(r -> r.getType() == ChatRequest.RequestType.TEAM_RECRUIT)
                .map(ChatRequest::getId).toList();
        if (!teamIds.isEmpty()) teamApplications.decideForRequests(teamIds, ApplicationStatus.REJECTED);
        requests.forEach(ChatRequest::reject);
    }

    @Transactional
    public void rejectAllCoffeeChatRequests(Long userId, ChatRequest.RequestType requestType) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        List<ChatRequest> requests = chatRequestRepository.findAllByReceiver_UserIdAndTypeAndStatus(
                userId, requestType, ChatRequest.RequestStatus.WAITING);

        rejectPendingRequests(requests);
    }

    @Transactional
    public void rejectAllTeamRecruitRequestsByRecruitment(Long userId, Long recruitmentId) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        List<ChatRequest> requests = chatRequestRepository.findAllByReceiver_UserIdAndTypeAndRecruitmentIdAndStatus(
                userId,
                ChatRequest.RequestType.TEAM_RECRUIT,
                recruitmentId,
                ChatRequest.RequestStatus.WAITING
        );

        rejectPendingRequests(requests);
    }

    public void closeChatRoom(Long roomId, Long userId) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        ChatRoom room = chatRoomRepository.findByUserIdWithDetailsForUpdate(roomId, userId)
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND));
        room.closeRoom();
        
        ChatRequest request = room.getRequest();
        if (request == null) {
            throw new CustomException(CoffeeChatErrorCode.REQUESTER_NOT_FOUND);
        }
        request.closeRequest();
        eventPublisher.publishEvent(new ChatRoomClosedCommittedEvent(roomId));
    }

    public void exitClosedChatRooms(List<Long> roomIds, Long userId) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        List<ChatRoom> rooms = new ArrayList<>();
        // Deduplicate and acquire room locks in a consistent order across overlapping batches.
        for (Long roomId : new TreeSet<>(roomIds)) {
            ChatRoom room = chatRoomRepository.findByParticipantForUpdate(roomId, userId)
                    .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND));
            if (room.getStatus() != ChatRoom.RoomStatus.CLOSE) {
                throw new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_CLOSED);
            }
            rooms.add(room);
        }
        // Validate the entire selection before changing any participant's visibility.
        rooms.forEach(room -> room.leaveClosedRoom(userId));
    }

    public void exitOfChatRoom(Long roomId, Long userId) {
        accountAccessGuard.requireAccessibleForUpdate(userId);
        ChatRoom room = chatRoomRepository.findByUserIdWithDetailsForUpdate(roomId, userId)
                .orElseThrow(() -> new CustomException(CoffeeChatErrorCode.CHATROOM_NOT_FOUND));
        room.leave(userId);

        ChatRequest request = room.getRequest();
        if (request == null) {
            throw new CustomException(CoffeeChatErrorCode.REQUESTER_NOT_FOUND);
        }
        request.closeRequest();
        eventPublisher.publishEvent(new ChatRoomClosedCommittedEvent(roomId));

    }

    private void publishAcceptedNotification(ChatRequest request, Long roomId) {
        Long receiverUserId = request.getRequester().getUserId(); // 요청자
        Long actorUserId = request.getReceiver().getUserId();     // 승인자

        if (request.getType() == ChatRequest.RequestType.TEAM_RECRUIT) {
            eventPublisher.publishEvent(new TeamRecruitAcceptedEvent(
                    receiverUserId, actorUserId, roomId, request.getRecruitmentId()
            ));
        } else {
            eventPublisher.publishEvent(new CoffeeChatAcceptedEvent(
                    receiverUserId, actorUserId, roomId, request.getId()
            ));
        }
    }

    private void rewardCoffeeChatAcceptedPoint(ChatRequest request) {
        Long requestId = request.getId();
        Long targetUserId = (request.getReceiver() == null) ? null : request.getReceiver().getUserId();
        Long opponentId = (request.getRequester() == null) ? null : request.getRequester().getUserId();

        if (requestId == null || targetUserId == null || opponentId == null) {
            throw new CustomException(ErrorCode.INTERNAL_ERROR);
        }
        if (request.getType() == ChatRequest.RequestType.COFFEE_CHAT) {
            pointService.earnCoffeeChatAccepted(targetUserId, opponentId, requestId, rewardCoffeeChatAccepted);
        } else {
            // The organizer accepts, but the applicant receives the reward.
            var status = request.getRequester().getStatus();
            if (penalties.blocksReward(opponentId, status)) return;
            pointService.earnTeamRecruitAccepted(opponentId, targetUserId, requestId, rewardCoffeeChatAccepted);
        }
    }

    private Users requireAuthenticatedUser(Long userId) {
        Users user = userRepository.findById(userId)
                .orElseThrow(() -> new CustomException(AuthErrorCode.INVALID_TOKEN));
        if (user.getStatus() == UserStatus.SUSPENDED) {
            throw new CustomException(AuthErrorCode.USER_SUSPENDED);
        }
        return user;
    }

    private String resolveRequestTitle(ChatRequest request) {
        if (request.getType() != ChatRequest.RequestType.TEAM_RECRUIT) {
            return COFFEE_CHAT_REQUEST_TITLE;
        }
        if (request.getRecruitmentId() == null) {
            return DELETED_RECRUITMENT_TITLE;
        }
        return recruitmentRepository.findById(request.getRecruitmentId())
                .map(TeamRecruitment::getTitle)
                .orElse(DELETED_RECRUITMENT_TITLE);
    }

    private String resolveRequestTitle(ChatRequest request, Map<Long, String> recruitmentTitleMap) {
        if (request.getType() != ChatRequest.RequestType.TEAM_RECRUIT) {
            return COFFEE_CHAT_REQUEST_TITLE;
        }
        return recruitmentTitleMap.getOrDefault(request.getRecruitmentId(), DELETED_RECRUITMENT_TITLE);
    }

    private String normalizeClientMessageId(String rawClientMessageId) {
        if (!StringUtils.hasText(rawClientMessageId)) {
            return UUID.randomUUID().toString();
        }

        try {
            String trimmed = rawClientMessageId.trim();
            String normalized = UUID.fromString(trimmed).toString();
            if (!normalized.equalsIgnoreCase(trimmed)) {
                throw new IllegalArgumentException("clientMessageId is not canonical");
            }
            return normalized;
        } catch (IllegalArgumentException e) {
            throw new CustomException(CoffeeChatErrorCode.INVALID_CLIENT_MESSAGE_ID, e);
        }
    }
}
