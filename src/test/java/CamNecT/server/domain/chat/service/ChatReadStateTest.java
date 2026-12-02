package CamNecT.server.domain.chat.service;

import CamNecT.server.domain.activity.repository.recruitment.TeamRecruitmentRepository;
import CamNecT.server.domain.chat.dto.message.ChatReadEvent;
import CamNecT.server.domain.chat.event.ChatReadCommittedEvent;
import CamNecT.server.domain.chat.repository.ChatRepository;
import CamNecT.server.domain.chat.repository.ChatRequestRepository;
import CamNecT.server.domain.chat.repository.ChatRoomRepository;
import CamNecT.server.domain.profile.components.majors.repository.MajorRepository;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.repository.UserProfileRepository;
import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.domain.users.repository.UserTagMapRepository;
import CamNecT.server.global.common.auth.AccountAccessGuard;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.bydomains.AuthErrorCode;
import CamNecT.server.global.point.service.PointService;
import CamNecT.server.global.storage.service.PublicUrlIssuer;
import CamNecT.server.global.tag.repository.TagRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import CamNecT.server.domain.chat.dto.message.ChatReadRange;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatReadStateTest {

    @Mock UserRepository userRepository;
    @Mock ChatRepository chatRepository;
    @Mock ChatRoomRepository chatRoomRepository;
    @Mock ChatRequestRepository chatRequestRepository;
    @Mock TagRepository tagRepository;
    @Mock UserProfileRepository userProfileRepository;
    @Mock UserTagMapRepository userTagMapRepository;
    @Mock MajorRepository majorRepository;
    @Mock TeamRecruitmentRepository recruitmentRepository;
    @Mock PublicUrlIssuer publicUrlIssuer;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock ChatPresenceService presenceService;
    @Mock PointService pointService;
    @Mock AccountAccessGuard accountAccessGuard;

    @InjectMocks ChatService chatService;

    @Test
    void acknowledgementPublishesGreatestReadMessageId() {
        Users reader = Users.builder().userId(1L).status(UserStatus.ACTIVE).build();
        var boundary = mock(ChatRepository.UnreadBoundary.class);
        when(boundary.getFirstId()).thenReturn(10L);
        when(boundary.getLastId()).thenReturn(20L);
        when(chatRepository.existsByRoom_IdAndId(99L, 10L)).thenReturn(true);
        when(chatRepository.existsByRoom_IdAndId(99L, 20L)).thenReturn(true);

        when(accountAccessGuard.requireAccessibleForUpdate(1L)).thenReturn(reader);
        when(chatRoomRepository.existsAccessibleByUserId(99L, 1L)).thenReturn(true);
        when(chatRepository.findUnreadBoundary(99L, 1L)).thenReturn(Optional.of(boundary));
        when(chatRepository.markUnreadRange(eq(99L), eq(1L), eq(10L), eq(20L), any())).thenReturn(2);
        assertThat(chatService.acknowledgeMessages(99L, 1L, new ChatReadRange(10L, 20L)).updatedCount()).isEqualTo(2);

        ArgumentCaptor<ChatReadCommittedEvent> eventCaptor =
                ArgumentCaptor.forClass(ChatReadCommittedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        ChatReadCommittedEvent event = eventCaptor.getValue();
        ChatReadEvent readEvent = event.readEvent();
        assertThat(readEvent.getLastReadMessageId()).isEqualTo(20L);
        assertThat(event.readerId()).isEqualTo(1L);
    }

    @Test
    void staleReaderEntityIsRevalidatedByIdBeforeReadStateChanges() {
        Users staleReader = Users.builder().userId(1L).status(UserStatus.ACTIVE).build();
        CustomException denied = new CustomException(AuthErrorCode.USER_WITHDRAWN);
        when(accountAccessGuard.requireAccessibleForUpdate(1L)).thenThrow(denied);

        CustomException actual = assertThrows(
                CustomException.class,
                () -> chatService.firstUnreadForSubscription(99L, staleReader)
        );

        assertThat(actual).isSameAs(denied);
        verify(accountAccessGuard).requireAccessibleForUpdate(1L);
        verifyNoInteractions(chatRoomRepository, chatRepository, eventPublisher);
    }
}
