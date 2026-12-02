package CamNecT.server.global.notification.service;

import CamNecT.server.global.common.config.QuerydslConfig;
import CamNecT.server.global.notification.repository.NotificationRepository;
import CamNecT.server.global.notification.util.FCMSender;
import CamNecT.server.global.notification.util.NotificationLinkResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = "spring.datasource.name=follower-post-delivery-test")
@org.springframework.test.annotation.DirtiesContext
@Import(QuerydslConfig.class)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class FollowerPostDeliveryIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired NotificationRepository notifications;

    @Test void committedPostEnqueuesOnlyItsFollowersAndRetriesOnlyTheFailedDevice() throws Exception {
        var tx = new TransactionTemplate(manager);
        var devices = mock(PushDeviceService.class);
        when(devices.findEnabledTokens(12L)).thenReturn(List.of("first", "second"));
        var fcm = mock(FCMSender.class);
        when(fcm.sendToTokens(eq(List.of("first")), any())).thenReturn(new FCMSender.SendResult(1, 1, 0, List.of()));
        when(fcm.sendToTokens(eq(List.of("second")), any())).thenReturn(
                new FCMSender.SendResult(1, 0, 1, List.of()), new FCMSender.SendResult(1, 1, 0, List.of()));
        var links = mock(NotificationLinkResolver.class);
        when(links.resolveOrFallback(any())).thenReturn("/post/5");
        // TIMESTAMP(6) rounds this instant upward unless the worker normalizes its clock.
        var clock = Clock.fixed(java.time.Instant.parse("2026-12-02T03:00:00.123456789Z"), java.time.ZoneOffset.UTC);
        var worker = new FollowerPostDeliveryService(jdbc, tx, new NotificationService(notifications, null, null, null),
                links, mock(NotificationWsPublisher.class), devices, fcm, clock);
        jdbc.update("""
                INSERT INTO users (user_id, username, password_hash, name, role, status, created_at, updated_at)
                SELECT x, CONCAT('follower-test', x), 'unused', 'name', 'USER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                FROM SYSTEM_RANGE(10,12)
                """);
        jdbc.update("INSERT INTO boards(board_id, code, name) VALUES (1, 'INFO', 'info')");
        jdbc.update("""
                INSERT INTO posts (post_id, board_id, user_id, title, context, status, access_type, is_anonymous, created_at, updated_at)
                SELECT x, 1, 10, 'title', 'content', 'PUBLISHED', 'FREE', false, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                FROM SYSTEM_RANGE(4,6)
                """);
        jdbc.update("INSERT INTO user_follow(follower_id, following_id, created_at, updated_at) VALUES (12, 10, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        tx.executeWithoutResult(status -> { worker.enqueue(4L, 10L, "rolled back"); status.setRollbackOnly(); });
        tx.executeWithoutResult(status -> worker.enqueue(5L, 10L, "posted"));
        verifyNoInteractions(devices, fcm);
        for (int count = 0; count < 4; count++) assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE post_id = 5", Integer.class)).isOne();
        assertThat(jdbc.update("UPDATE follower_post_deliveries SET available_at = ? WHERE post_id = 5",
                LocalDateTime.now(clock).minusMinutes(1))).isOne();
        assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        verify(fcm).sendToTokens(eq(List.of("first")), any());
        verify(fcm, times(2)).sendToTokens(eq(List.of("second")), any());
        tx.executeWithoutResult(status -> worker.enqueue(6L, 10L, "hidden"));
        jdbc.update("UPDATE posts SET status = 'HIDDEN' WHERE post_id = 6");
        assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE post_id = 6", Integer.class)).isZero();
        worker.stop();
    }
}
