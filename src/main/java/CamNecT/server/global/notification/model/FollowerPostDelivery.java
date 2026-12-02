package CamNecT.server.global.notification.model;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "follower_post_deliveries",
        uniqueConstraints = @UniqueConstraint(name = "uk_follower_post_channel", columnNames = {"post_id", "recipient_id", "channel_key"}),
        indexes = @Index(name = "idx_follower_post_due", columnList = "available_at,id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FollowerPostDelivery {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "post_id", nullable = false)
    private Long postId;
    @Column(name = "actor_id", nullable = false)
    private Long actorId;
    @Column(name = "recipient_id", nullable = false)
    private Long recipientId;
    @Column(nullable = false, length = 255)
    private String message;
    @Column(name = "channel_key", nullable = false, length = 64)
    private String channelKey;
    @Column(nullable = false)
    private int attempts;
    @Column(name = "available_at")
    private LocalDateTime availableAt;
}
