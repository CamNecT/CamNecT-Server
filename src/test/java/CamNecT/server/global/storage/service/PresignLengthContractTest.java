package CamNecT.server.global.storage.service;

import CamNecT.server.global.storage.config.PresignProps;
import CamNecT.server.global.storage.config.S3Props;
import CamNecT.server.global.storage.model.UploadPurpose;
import CamNecT.server.global.storage.repository.UploadTicketRepository;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PresignLengthContractTest {
    @Mock S3Presigner presigner;
    @Mock UploadTicketRepository tickets;
    @Spy S3Props s3 = new S3Props("bucket", "ap-northeast-2", "camnect");
    @Spy PresignProps props = new PresignProps(600, 300);
    @Mock Clock clock;
    @InjectMocks PresignEngine engine;

    @Test
    void signedPutBindsBrowserGeneratedLength() {
        try (var signer = S3Presigner.builder().region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .build()) {
            when(clock.instant()).thenReturn(java.time.Instant.EPOCH);
            when(clock.getZone()).thenReturn(java.time.ZoneOffset.UTC);
            when(presigner.presignPutObject(any(PutObjectPresignRequest.class)))
                    .thenAnswer(call -> signer.presignPutObject(call.<PutObjectPresignRequest>getArgument(0)));
            var response = engine.issueUpload(1L, UploadPurpose.REPORT_EVIDENCE, "reports",
                    "image/png", 256, "image.png");
            assertThat(URI.create(response.uploadUrl()).getQuery())
                    .matches(".*X-Amz-SignedHeaders=[^&]*content-length[^&]*(&.*)?");
            assertThat(response.requiredHeaders()).containsOnlyKeys("Content-Type");
        }
    }
}
