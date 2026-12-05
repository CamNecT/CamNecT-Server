package CamNecT.server.global.notification.service;

import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.global.common.config.QuerydslConfig;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.ErrorCode;
import CamNecT.server.global.notification.dto.request.AdminAnnouncementRequest;
import CamNecT.server.global.notification.event.AdminAnnouncementNotifiableEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(showSql = false, properties = "spring.datasource.name=admin-announcement-job-test")
@org.springframework.test.annotation.DirtiesContext
@Import(QuerydslConfig.class)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AdminAnnouncementJobIntegrationTest {
    @Autowired NamedParameterJdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager manager;

    @Test void retriesAfterFirstFiveHundredCommitWithoutRepeatingOrExpandingTheAudience() throws Exception {
        var db = jdbc.getJdbcTemplate();
        db.update("""
                INSERT INTO users (user_id, username, password_hash, name, role, status, created_at, updated_at)
                SELECT x, CONCAT('member', x), 'unused', 'member', 'USER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
                FROM SYSTEM_RANGE(7001,7501)
                """);
        var fail = new AtomicBoolean(true);
        var batches = new AdminAnnouncementBatchService(event -> {
            var notice = (AdminAnnouncementNotifiableEvent) event;
            db.update("""
                    INSERT INTO notifications(receiver_user_id, type, message, is_read, created_at)
                    VALUES (?, 'ADMIN_ANNOUNCEMENT', ?, false, CURRENT_TIMESTAMP)
                    """, notice.receiverUserId(), notice.message());
            if (notice.receiverUserId() == 7501L && fail.getAndSet(false)) throw new IllegalStateException("interrupted");
        });
        var jobs = new AdminAnnouncementJobService(jdbc, users, batches, new TransactionTemplate(manager), new ObjectMapper());
        var request = new AdminAnnouncementRequest("message", null, AdminAnnouncementRequest.TargetType.ALL, null);
        assertThatThrownBy(() -> jobs.send(7001L, "first", request)).hasMessage("interrupted");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notifications WHERE message = 'message'", Long.class)).isEqualTo(500);
        db.update("""
                INSERT INTO users (user_id, username, password_hash, name, role, status, created_at, updated_at)
                VALUES (7502, 'late-member', 'unused', 'member', 'USER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        assertThat(jobs.send(7001L, "first", request)).isEqualTo(501);
        assertThat(jobs.send(7001L, "first", request)).isEqualTo(501);
        assertThat(db.queryForObject("SELECT COUNT(DISTINCT receiver_user_id) FROM notifications WHERE message = 'message'", Long.class))
                .isEqualTo(501);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notifications WHERE message = 'message'", Long.class)).isEqualTo(501);
        var changed = new AdminAnnouncementRequest("changed", null, AdminAnnouncementRequest.TargetType.ALL, null);
        assertThatExceptionOfType(CustomException.class).isThrownBy(() -> jobs.send(7001L, "first", changed))
                .extracting(CustomException::getErrorCode).isEqualTo(ErrorCode.CONFLICT);
        var chosen = new AdminAnnouncementRequest("selected", null, AdminAnnouncementRequest.TargetType.USERS, List.of(7502L, 7501L, 7502L));
        assertThat(jobs.send(7001L, "second", chosen)).isEqualTo(2);
        var reordered = new AdminAnnouncementRequest("selected", "", AdminAnnouncementRequest.TargetType.USERS, List.of(7501L, 7502L));
        assertThat(jobs.send(7001L, "second", reordered)).isEqualTo(2);
        try (var concurrent = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<Long> retry = () -> {
                start.await();
                return jobs.send(7001L, "concurrent", chosen);
            };
            var first = concurrent.submit(retry);
            var second = concurrent.submit(retry);
            start.countDown();
            assertThat(first.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(2);
            assertThat(second.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(2);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notifications WHERE message = 'selected'", Long.class)).isEqualTo(4);
    }
}
