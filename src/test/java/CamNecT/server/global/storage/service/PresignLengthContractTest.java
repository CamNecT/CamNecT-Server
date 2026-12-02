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
import static org.mockito.Mockito.mock;

class PresignLengthContractTest {
    @Test
    void signedPutBindsBrowserGeneratedLength() {
        try (var signer = S3Presigner.builder().region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .build()) {
            var engine = new PresignEngine(signer, null, new S3Props("bucket", "ap-northeast-2", "camnect"),
                    new PresignProps(600, 300), mock(UploadTicketRepository.class), Clock.systemUTC());
            var response = engine.issueUpload(1L, UploadPurpose.REPORT_EVIDENCE, "reports",
                    "image/png", 256, "image.png");
            assertThat(URI.create(response.uploadUrl()).getQuery())
                    .matches(".*X-Amz-SignedHeaders=[^&]*content-length[^&]*(&.*)?");
            assertThat(response.requiredHeaders()).containsOnlyKeys("Content-Type");
        }
    }
}
