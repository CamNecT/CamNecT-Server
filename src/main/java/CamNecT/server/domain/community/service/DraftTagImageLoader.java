package CamNecT.server.domain.community.service;

import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.bydomains.StorageErrorCode;
import CamNecT.server.global.storage.config.S3Props;
import CamNecT.server.global.storage.model.UploadPurpose;
import CamNecT.server.global.storage.repository.UploadTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Set;

@Component
@RequiredArgsConstructor
class DraftTagImageLoader {
    private static final int MAX_IMAGE_BYTES = 8_000_000;
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private final UploadTicketRepository tickets;
    private final S3Client s3;
    private final S3Props s3Props;
    private final Clock clock;

    byte[] load(Long userId, String key) {
        var ticket = tickets.findByStorageKey(key)
                .filter(t -> t.getUserId().equals(userId) && t.getPurpose() == UploadPurpose.COMMUNITY_POST_ATTACHMENT)
                .orElseThrow(() -> new CustomException(StorageErrorCode.UPLOAD_TICKET_NOT_FOUND));
        if (!ticket.isUsable(LocalDateTime.now(clock))) {
            throw new CustomException(StorageErrorCode.UPLOAD_TICKET_EXPIRED_OR_USED);
        }
        if (!IMAGE_TYPES.contains(ticket.getContentType())) throw new CustomException(StorageErrorCode.UNSUPPORTED_CONTENT_TYPE);
        if (ticket.getSize() > MAX_IMAGE_BYTES) throw new CustomException(StorageErrorCode.FILE_TOO_LARGE);
        if (ticket.getSize() <= 0) throw new CustomException(StorageErrorCode.EMPTY_FILE_NOT_ALLOWED);

        // The presigned PUT constrains the MIME type, but the client can upload more bytes than declared.
        // Read at most one extra byte to detect an oversized object in the same version that we classify.
        var request = GetObjectRequest.builder().bucket(s3Props.bucket()).key(ticket.getStorageKey())
                .range("bytes=0-" + ticket.getSize())
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(8))).build();
        try {
            var object = s3.getObjectAsBytes(request);
            byte[] bytes = object.asByteArrayUnsafe();
            if (bytes.length == 0 || bytes.length > ticket.getSize()
                    || !ticket.getContentType().equals(object.response().contentType())) {
                throw new CustomException(StorageErrorCode.UPLOAD_TICKET_MISMATCHED_OBJECT);
            }
            return bytes;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) throw new CustomException(StorageErrorCode.STORAGE_NOT_FOUND);
            if (ex.statusCode() == 416) throw new CustomException(StorageErrorCode.EMPTY_FILE_NOT_ALLOWED);
            throw new CustomException(StorageErrorCode.STORAGE_DOWNLOAD_FAILED, ex);
        } catch (SdkException ex) {
            throw new CustomException(StorageErrorCode.STORAGE_DOWNLOAD_FAILED, ex);
        }
    }
}
