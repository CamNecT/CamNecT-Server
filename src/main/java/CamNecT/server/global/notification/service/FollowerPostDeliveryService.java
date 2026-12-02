package CamNecT.server.global.notification.service;

import CamNecT.server.global.notification.dto.NotificationPushPayload;
import CamNecT.server.global.notification.event.SimpleNotifiableEvent;
import CamNecT.server.global.notification.model.NotificationType;
import CamNecT.server.global.notification.util.FCMSender;
import CamNecT.server.global.notification.util.NotificationLinkResolver;
import CamNecT.server.global.notification.util.NotificationUtil;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@Slf4j
@RequiredArgsConstructor
public class FollowerPostDeliveryService {
    private static final NotificationType TYPE = NotificationType.FOLLOWING_POSTED;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final NotificationService notifications;
    private final NotificationLinkResolver links;
    private final NotificationWsPublisher websocket;
    private final PushDeviceService devices;
    private final FCMSender fcm;
    private final Clock clock;

    private final AtomicBoolean running = new AtomicBoolean();
    private final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Long postId, Long actorId, String message) {
        jdbc.update("""
                INSERT INTO follower_post_deliveries
                    (post_id, actor_id, recipient_id, message, channel_key, attempts, available_at)
                SELECT ?, ?, follower_id, ?, 'inbox', 0, ? FROM user_follow
                WHERE following_id = ? AND follower_id <> ?
                """, postId, actorId, message, now(), actorId, actorId);
    }

    @Scheduled(fixedDelayString = "${app.notification.follower-poll-ms:2000}",
               initialDelayString = "${app.notification.follower-poll-ms:2000}")
    public void poll() {
        if (running.compareAndSet(false, true)) {
            executor.execute(() -> {
                try {
                    for (int i = 0; i < 100 && !Thread.currentThread().isInterrupted() && processOne(); i++) {
                        // A run handles at most 100 queued channels.
                    }
                } catch (RuntimeException e) {
                    log.error("Follower post queue read failed", e);
                } finally {
                    running.set(false);
                }
            });
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    private record Delivery(long id, long postId, long actorId, long recipientId,
                            String message, String channel, int attempt) {}

    boolean processOne() {
        Delivery delivery = transaction.execute(status -> {
            LocalDateTime now = now();
            var due = jdbc.query("""
                    SELECT id, post_id, actor_id, recipient_id, message, channel_key, attempts
                    FROM follower_post_deliveries WHERE available_at <= ?
                    ORDER BY available_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                    """, (rs, i) -> new Delivery(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4),
                    rs.getString(5), rs.getString(6), rs.getInt(7) + 1), now);
            if (due.isEmpty()) return null;
            var claim = due.getFirst();
            jdbc.update("UPDATE follower_post_deliveries SET attempts = ?, available_at = ? WHERE id = ?",
                    claim.attempt(), now.plusMinutes(10), claim.id());
            return claim;
        });
        if (delivery == null) return false;
        try {
            if (!stillDeliverable(delivery)) {
                finish(delivery);
            } else if ("inbox".equals(delivery.channel())) {
                transaction.executeWithoutResult(status -> createInboxAndChannels(delivery));
            } else {
                send(delivery);
                finish(delivery);
            }
        } catch (Exception e) {
            int attempt = delivery.attempt();
            LocalDateTime retry = attempt >= 5 ? null : now().plusMinutes(1L << (attempt - 1));
            jdbc.update("UPDATE follower_post_deliveries SET available_at = ? WHERE id = ? AND attempts = ?",
                    retry, delivery.id(), attempt);
            log.error("Follower post delivery failed id={} attempt={} retryAt={} error={}",
                    delivery.id(), attempt, retry, e.getClass().getSimpleName());
        }
        return true;
    }

    private boolean stillDeliverable(Delivery d) {
        int count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM posts p
                JOIN user_follow f ON f.following_id = p.user_id AND f.follower_id = ?
                JOIN users actor ON actor.user_id = p.user_id
                JOIN users receiver ON receiver.user_id = f.follower_id
                WHERE p.post_id = ? AND p.user_id = ? AND p.status = 'PUBLISHED' AND p.is_anonymous = false
                  AND actor.status NOT IN ('WITHDRAWN', 'SUSPENDED')
                  AND receiver.status NOT IN ('WITHDRAWN', 'SUSPENDED')
                """, Integer.class, d.recipientId(), d.postId(), d.actorId());
        return count > 0;
    }

    private void createInboxAndChannels(Delivery d) {
        // Deleting the claim and inserting its children commit together with the inbox row.
        if (finish(d) == 0) return;
        notifications.create(d.recipientId(), d.actorId(), TYPE, d.message(), d.postId(), null, null, link(d));
        addChannel(d, "websocket");
        for (String token : devices.findEnabledTokens(d.recipientId())) {
            addChannel(d, tokenHash(token));
        }
    }

    private void addChannel(Delivery d, String channel) {
        jdbc.update("""
                INSERT INTO follower_post_deliveries
                    (post_id, actor_id, recipient_id, message, channel_key, attempts, available_at)
                VALUES (?, ?, ?, ?, ?, 0, ?)
                """, d.postId(), d.actorId(), d.recipientId(), d.message(), channel, now());
    }

    private int finish(Delivery d) {
        return jdbc.update("DELETE FROM follower_post_deliveries WHERE id = ? AND attempts = ?", d.id(), d.attempt());
    }

    private String link(Delivery d) {
        return links.resolveOrFallback(SimpleNotifiableEvent.of(d.recipientId(), d.actorId(),
                TYPE, d.message(), d.postId(), null));
    }

    private void send(Delivery d) throws Exception {
        String title = NotificationUtil.titleOf(TYPE);
        String link = link(d);
        if ("websocket".equals(d.channel())) {
            websocket.sendToUser(d.recipientId(), new NotificationPushPayload(TYPE.name(), title, d.message(),
                    d.postId(), null, null, link));
            return;
        }
        for (String token : devices.findEnabledTokens(d.recipientId())) {
            if (!d.channel().equals(tokenHash(token))) continue;
            var result = fcm.sendToTokens(List.of(token), Map.of("type", TYPE.name(), "title", title,
                    "body", d.message(), "link", link, "postId", Long.toString(d.postId())));
            if (result.invalidTokens().contains(token)) {
                devices.disableTokens(List.of(token));
            } else if (result.failure() > 0) {
                throw new IllegalStateException("Temporary FCM failure");
            }
            return;
        }
    }

    private static String tokenHash(String token) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
