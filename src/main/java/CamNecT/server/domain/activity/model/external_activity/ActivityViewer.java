package CamNecT.server.domain.activity.model.external_activity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.LocalDateTime;

@Entity
@Table(name = "activity_viewers")
public class ActivityViewer {
    @Embeddable
    public record Key(Long activityId, Long userId) implements Serializable {}

    @EmbeddedId
    private Key id;

    @Column(nullable = false)
    private LocalDateTime lastCountedAt;
}
