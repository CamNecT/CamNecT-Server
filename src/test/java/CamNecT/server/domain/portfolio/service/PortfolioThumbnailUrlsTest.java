package CamNecT.server.domain.portfolio.service;

import CamNecT.server.global.storage.config.CdnProps;
import CamNecT.server.global.storage.config.PresignProps;
import CamNecT.server.global.storage.config.S3Props;
import CamNecT.server.global.storage.service.PublicUrlIssuer;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortfolioThumbnailUrlsTest {
    static final String DEFAULT = "camnect/portfolio/default/camnect_default_portfolio_thumbnail.png";
    private static final String KEY = "camnect/portfolio/user-1/portfolio-11/thumbnail/image.jpg";
    @Test void signsOnlyTheRequestedProjectAndReturnsTheSharedDefaultForUntrustedValues() {
        var publicUrls = new PublicUrlIssuer(new CdnProps("https://cdn.example.org"));
        try (var signer = S3Presigner.builder().region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("unit-test", "unit-test"))).build()) {
            var urls = new PortfolioThumbnailUrls(signer, new S3Props("test-bucket", "ap-northeast-2", "camnect"),
                    new PresignProps(600, 900), new CdnProps("https://cdn.example.org"), publicUrls);
            for (var stored : List.of(KEY, "/" + KEY, "https://cdn.example.org/" + KEY, "https://cdn.camnect.site/" + KEY)) {
                var url = URI.create(urls.forProject(1L, 11L, stored));
                assertThat(url.getPath()).endsWith("/" + KEY);
                String query = URLDecoder.decode(url.getRawQuery(), StandardCharsets.UTF_8);
                assertThat(query).contains("X-Amz-Signature=", "X-Amz-Expires=300", "response-cache-control=private, no-store");
            }
            for (var stored : List.of(DEFAULT, "", "기본이미지", "/root.jpg", "https://unknown.example/" + KEY,
                    KEY.replace("user-1/", "user-2/"), KEY.replace("portfolio-11/", "portfolio-12/"),
                    KEY.replace("/thumbnail/", "/assets/"), KEY.replace("image.jpg", "../other/image.jpg"),
                    KEY.replace("/portfolio/user-", "/temp/portfolio/user-"), KEY.replace("image.jpg", "page.html"),
                    KEY + "?signature=old", KEY.replace("image.jpg", "a%2Fb.jpg"))) {
                assertThat(urls.forProject(1L, 11L, stored)).isEqualTo("https://cdn.example.org/" + DEFAULT);
                assertThat(urls.ownedKey(1L, 11L, stored)).isNull();
            }
        }
    }

    @Test void cleanupOnlyTargetsAnObjectOwnedByTheDeletedProject() {
        var urls = new PortfolioThumbnailUrls(null, new S3Props("test-bucket", "ap-northeast-2", "camnect"), null,
                new CdnProps("https://cdn.example.org"), null);
        var cleanup = mock(CamNecT.server.global.storage.service.GlobalPresignMethods.class);
        var attachments = new PortfolioAttachmentService(null, null, null, cleanup, null, null, urls);
        var project = CamNecT.server.domain.portfolio.model.PortfolioProject.builder().portfolioId(11L).userId(1L).build();
        for (var stored : List.of(DEFAULT, KEY.replace("portfolio-11/", "portfolio-12/"))) {
            project.updateThumbnail(stored);
            attachments.deleteAllFilesAfterCommit(project);
        }
        verify(cleanup, times(2)).deleteAfterCommit(java.util.Set.of());
        project.updateThumbnail("https://cdn.example.org/" + KEY);
        attachments.deleteAllFilesAfterCommit(project);
        verify(cleanup).deleteAfterCommit(java.util.Set.of(KEY));
    }

    @Test void signingFailureNeverFallsBackToTheUploadPublicAddress() {
        var signer = mock(S3Presigner.class);
        when(signer.presignGetObject(any(software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest.class)))
                .thenThrow(new IllegalStateException("signer unavailable"));
        var urls = new PortfolioThumbnailUrls(signer, new S3Props("test-bucket", "ap-northeast-2", ""),
                new PresignProps(600, 300), new CdnProps(""), new PublicUrlIssuer(new CdnProps("")));
        assertThat(urls.forProject(1L, 11L, KEY)).isEqualTo("https://cdn.camnect.site/" + DEFAULT);
        assertThat(urls.ownedKey(1L, 11L, "/portfolio/user-1/portfolio-11/thumbnail/old.webp"))
                .isEqualTo("/portfolio/user-1/portfolio-11/thumbnail/old.webp");
    }
}
