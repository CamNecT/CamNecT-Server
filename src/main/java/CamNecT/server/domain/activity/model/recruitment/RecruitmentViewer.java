package CamNecT.server.domain.activity.model.recruitment;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.LocalDateTime;

@Entity
@Table(name = "recruitment_viewers")
public class RecruitmentViewer {
    @Embeddable
    public record Key(Long recruitId, Long userId) implements Serializable {}

    @EmbeddedId
    private Key id;

    @Column(nullable = false)
    private LocalDateTime lastCountedAt;
}
