package CamNecT.server.domain.activity.ingestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.activity-import")
public record ActivityImportProperties(boolean enabled, String sharedSecret, Long authorUserId, String authorUsername) {
    static final String SERVICE_AUTHOR_USERNAME = "camnect";

    public ActivityImportProperties {
        if (authorUsername == null || authorUsername.isBlank()) authorUsername = SERVICE_AUTHOR_USERNAME;
    }
}
