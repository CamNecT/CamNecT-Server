package CamNecT.server.domain.portfolio.service;

import CamNecT.server.global.storage.config.CdnProps;
import CamNecT.server.global.storage.config.PresignProps;
import CamNecT.server.global.storage.config.S3Props;
import CamNecT.server.global.storage.service.PublicUrlIssuer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.time.Duration;
import java.util.regex.Pattern;

@Component
@Slf4j
@RequiredArgsConstructor
public class PortfolioThumbnailUrls {
    private static final String DEFAULT_KEY = "camnect/portfolio/default/camnect_default_portfolio_thumbnail.png";
    private static final String ORIGINAL_CDN = "https://cdn.camnect.site";
    private static final Pattern IMAGE = Pattern.compile("[a-zA-Z0-9_-]+(?:\\.[a-zA-Z0-9_-]+)*\\.(?i:jpg|jpeg|png|webp)");
    private final S3Presigner signer;
    private final S3Props s3;
    private final PresignProps presign;
    private final CdnProps cdn;
    private final PublicUrlIssuer publicUrls;

    public String forProject(Long ownerId, Long projectId, String stored) {
        String key = ownedKey(ownerId, projectId, stored);
        if (key != null) {
            try {
                var request = GetObjectRequest.builder().bucket(s3.bucket()).key(key)
                        .responseCacheControl("private, no-store").responseContentDisposition("inline").build();
                long ttl = Math.min(300, presign.downloadExpirationSeconds());
                return signer.presignGetObject(GetObjectPresignRequest.builder()
                        .signatureDuration(Duration.ofSeconds(ttl)).getObjectRequest(request).build()).url().toString();
            } catch (RuntimeException e) {
                log.warn("Portfolio thumbnail signing failed portfolioId={} error={}", projectId, e.getClass().getSimpleName());
            }
        }
        String fallback = publicUrls.issuePublicUrl(DEFAULT_KEY);
        return StringUtils.hasText(fallback) ? fallback : ORIGINAL_CDN + "/" + DEFAULT_KEY;
    }

    String ownedKey(Long ownerId, Long projectId, String stored) {
        if (!StringUtils.hasText(stored) || ownerId == null || ownerId < 1 || projectId == null || projectId < 1) return null;
        String key = stored.trim();
        String cdnBase = cdn.baseUrl() == null ? "" : cdn.baseUrl().replaceAll("/+$", "");
        if (!cdnBase.isEmpty() && key.startsWith(cdnBase + "/")) {
            key = key.substring(cdnBase.length() + 1);
        } else if (key.startsWith(ORIGINAL_CDN + "/")) {
            key = key.substring(ORIGINAL_CDN.length() + 1);
        }
        int end = key.lastIndexOf('/');
        if (end < 0 || !IMAGE.matcher(key.substring(end + 1)).matches()) return null;
        String folder = key.substring(0, end);
        String relative = "portfolio/user-" + ownerId + "/portfolio-" + projectId + "/thumbnail";
        String root = s3.prefix() == null ? "" : s3.prefix().replaceAll("^/+|/+$", "");
        if (folder.equals(relative) || folder.equals("/" + relative)) return key;
        // Older CDN paths can carry a leading slash in front of the configured bucket prefix.
        String prefixed = key.startsWith("/") ? key.substring(1) : key;
        String prefixedFolder = prefixed.substring(0, prefixed.lastIndexOf('/'));
        if (prefixedFolder.equals("camnect/" + relative) || prefixedFolder.equals(root + "/" + relative)) {
            return prefixed;
        }
        return null;
    }
}
