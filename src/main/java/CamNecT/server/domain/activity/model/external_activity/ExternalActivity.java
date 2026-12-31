package CamNecT.server.domain.activity.model.external_activity;

import CamNecT.server.domain.activity.dto.request.ActivityRequest;
import CamNecT.server.domain.activity.dto.request.AdminActivityRequest;
import CamNecT.server.domain.activity.model.enums.ActivityCategory;
import CamNecT.server.domain.activity.model.enums.ActivityStatus;
import CamNecT.server.domain.users.model.Users;
import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.SQLRestriction;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "external_activities")
@SQLRestriction("moderation_hidden = false")
@Getter
@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExternalActivity {

    // Derived on each read, including for old imports. Keep the managed row accessible
    // to the importer, expiry scheduler and admins while waiting for a tag.
    @JsonIgnore
    @Formula("""
            (case when exists (select 1 from activity_imports ji
                               where ji.activity_id = {alias}.activity_id
                                 and locate('KONKUK_JOB_4084#', ji.source_id) = 1)
                    and not exists (select 1 from external_activity_tags jt
                                    where jt.activity_id = {alias}.activity_id)
                  then true else false end)
            """)
    private boolean awaitingJobTags;

    public String titleForRecruitment() {
        return awaitingJobTags ? "비공개 공고" : title;
    }

    @ColumnDefault("false")
    @Column(name = "moderation_hidden", nullable = false)
    private boolean moderationHidden;

    public void hideForModeration() {
        moderationHidden = true;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "activity_id")
    private Long activityId;

    @JsonIgnore
    @ColumnDefault("0")
    @Column(name = "view_count", nullable = false, insertable = false, updatable = false)
    private long viewCount;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 50)
    private ActivityCategory category;

    @Column(name = "organizer", length = 100)
    private String organizer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private Users user;

    @Column(name = "region", length = 50)
    private String region;

    @Column(name = "target_description", length = 300)
    private String targetDescription;

    @Column(name = "thumbnail_key", length = 500)
    private String thumbnailKey;

    @Column(name = "apply_start_date")
    private LocalDate applyStartDate;

    @Column(name = "apply_end_date")
    private LocalDate applyEndDate;

    /** Exact imported deadline, stored in UTC. Null when the source provides only a date. */
    @Column(name = "apply_end_at")
    private java.time.Instant applyEndAt;

    @Column(name = "result_announce_date")
    private LocalDate resultAnnounceDate;

    @Column(name = "official_url", length = 500)
    private String officialUrl;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActivityStatus status = ActivityStatus.OPEN;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "context_title", length = 200)
    private String contextTitle;

    @Lob
    @Column(name = "context", columnDefinition = "TEXT")
    private String context;

    public void updateThumbnailKey(String thumbnailKey) {
        this.thumbnailKey = thumbnailKey;
    }

    public void update(ActivityRequest request) {
        this.title = request.title();
        this.category = request.category();
        this.context = request.content();
    }

    public void updateAdmin(AdminActivityRequest request) {
        this.applyEndAt = null;
        this.title = request.title();
        this.category = request.category();
        this.organizer = request.organizer();
        this.targetDescription = request.targetDescription();
        this.applyStartDate = request.applyStartDate();
        this.applyEndDate = request.applyEndDate();
        this.resultAnnounceDate = request.resultAnnounceDate();
        this.officialUrl = request.officialUrl();
        this.contextTitle = request.contextTitle();
        this.context = request.content();
    }

    public void close() {
        this.status = ActivityStatus.CLOSED;
    }

    public void applyImported(AdminActivityRequest request, java.time.Instant deadline, ActivityStatus status) {
        updateAdmin(request);
        this.applyEndAt = deadline;
        this.status = status;
    }
}
