package CamNecT.server.global.notification.model;

import jakarta.persistence.*;

@Entity
@Table(name = "admin_announcement_jobs")
public class AdminAnnouncementJob {
    @Id @Column(name = "job_key", length = 64)
    private String key;
    @Column(nullable = false, length = 64)
    private String fingerprint;
    @Column(nullable = false)
    private long total;
}
