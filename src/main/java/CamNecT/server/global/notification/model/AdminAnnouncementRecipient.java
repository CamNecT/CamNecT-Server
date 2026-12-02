package CamNecT.server.global.notification.model;

import jakarta.persistence.*;

@Entity
@Table(name = "admin_announcement_recipients",
        uniqueConstraints = @UniqueConstraint(name = "uk_announcement_job_recipient", columnNames = {"job_key", "recipient_id"}),
        indexes = @Index(name = "idx_announcement_pending", columnList = "job_key,processed,recipient_id"))
public class AdminAnnouncementRecipient {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_key", nullable = false, foreignKey = @ForeignKey(name = "fk_announcement_recipient_job"))
    private AdminAnnouncementJob job;
    @Column(name = "recipient_id", nullable = false)
    private long recipientId;
    @Column(nullable = false)
    private boolean processed;
}
