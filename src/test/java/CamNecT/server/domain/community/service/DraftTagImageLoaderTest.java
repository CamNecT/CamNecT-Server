package CamNecT.server.domain.community.service;

import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.bydomains.StorageErrorCode;
import CamNecT.server.global.storage.config.S3Props;
import CamNecT.server.global.storage.model.UploadPurpose;
import CamNecT.server.global.storage.model.UploadTicket;
import CamNecT.server.global.storage.repository.UploadTicketRepository;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DraftTagImageLoaderTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final UploadTicketRepository tickets = mock(UploadTicketRepository.class);
    private final S3Client s3 = mock(S3Client.class);
    private final DraftTagImageLoader loader = new DraftTagImageLoader(tickets, s3, new S3Props("bucket", "", ""), clock);

    private UploadTicket.UploadTicketBuilder ticket() {
        return UploadTicket.builder().storageKey("key").purpose(UploadPurpose.COMMUNITY_POST_ATTACHMENT)
                .userId(7L).size(3L).contentType("image/png").status(UploadTicket.Status.PENDING)
                .expiresAt(LocalDateTime.now(clock).plusMinutes(10));
    }

    private void reject(UploadTicket ticket, StorageErrorCode code) {
        when(tickets.findByStorageKey("key")).thenReturn(Optional.of(ticket));
        assertThatThrownBy(() -> loader.load(7L, "key")).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    void authorizePurposeOwnerStatusExpiryTypeAndSizeBeforeReading() {
        reject(ticket().userId(9L).build(), StorageErrorCode.UPLOAD_TICKET_NOT_FOUND);
        reject(ticket().purpose(UploadPurpose.REPORT_EVIDENCE).build(), StorageErrorCode.UPLOAD_TICKET_NOT_FOUND);
        reject(ticket().status(UploadTicket.Status.USED).build(), StorageErrorCode.UPLOAD_TICKET_EXPIRED_OR_USED);
        reject(ticket().expiresAt(LocalDateTime.now(clock)).build(), StorageErrorCode.UPLOAD_TICKET_EXPIRED_OR_USED);
        reject(ticket().contentType("application/pdf").build(), StorageErrorCode.UNSUPPORTED_CONTENT_TYPE);
        reject(ticket().size(8_000_001L).build(), StorageErrorCode.FILE_TOO_LARGE);
        verifyNoInteractions(s3);
    }

    @Test
    void checkActualSizeAndTypeAndLeaveTicketAvailableForPublishing() {
        var ticket = ticket().build();
        when(tickets.findByStorageKey("key")).thenReturn(Optional.of(ticket));
        when(s3.getObjectAsBytes(any(GetObjectRequest.class))).thenAnswer(call -> {
            GetObjectRequest req = call.getArgument(0);
            assertThat(req.bucket()).isEqualTo("bucket");
            assertThat(req.key()).isEqualTo("key");
            assertThat(req.range()).isEqualTo("bytes=0-3");
            return ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("image/png").build(),
                    new byte[]{1, 2, 3});
        });
        assertThat(loader.load(7L, "key")).containsExactly(1, 2, 3);
        assertThat(ticket.isUsable(LocalDateTime.now(clock))).isTrue();
        doReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("image/png").build(),
                new byte[4])).when(s3).getObjectAsBytes(any(GetObjectRequest.class));
        reject(ticket, StorageErrorCode.UPLOAD_TICKET_MISMATCHED_OBJECT);
        doReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().contentType("image/webp").build(),
                new byte[3])).when(s3).getObjectAsBytes(any(GetObjectRequest.class));
        reject(ticket, StorageErrorCode.UPLOAD_TICKET_MISMATCHED_OBJECT);
        verify(tickets, times(3)).findByStorageKey("key");
        verifyNoMoreInteractions(tickets);
    }
}
