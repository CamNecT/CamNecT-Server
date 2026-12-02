package CamNecT.server.global.common.view;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

@Repository
@RequiredArgsConstructor
public class ViewCountWindow {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final JdbcTemplate jdbc;

    public enum Target {
        POST("post_viewers", "post_id"),
        ACTIVITY("activity_viewers", "activity_id"),
        RECRUITMENT("recruitment_viewers", "recruit_id");

        private final String table;
        private final String column;

        Target(String table, String column) {
            this.table = table;
            this.column = column;
        }
    }

    private record Receipt(LocalDateTime now, LocalDateTime lastCountedAt, boolean present) {}

    // The caller holds the counter row's write lock until both the receipt and increment commit.
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claim(Target target, long contentId, long userId) {
        // Epoch seconds and fractional seconds use the same database statement clock in any session zone.
        String read = "SELECT UNIX_TIMESTAMP(), EXTRACT(MICROSECOND FROM CURRENT_TIMESTAMP(6)), v.last_counted_at, v.user_id "
                + "FROM (SELECT 1 AS anchor) c LEFT JOIN " + target.table + " v ON v." + target.column
                + " = ? AND v.user_id = ?";
        Receipt receipt = jdbc.queryForObject(read, (row, index) -> new Receipt(
                LocalDateTime.ofEpochSecond(row.getLong(1), row.getInt(2) * 1_000, ZoneOffset.UTC),
                row.getObject(3, LocalDateTime.class), row.getObject(4) != null), contentId, userId);
        LocalDateTime now = receipt.now();
        LocalDateTime cutoff = now.minusDays(1);
        // A repeat within the window needs no receipt writes. Recheck eligibility in the UPDATE
        // below when a transaction's consistent read predates another committed view.
        if (receipt.lastCountedAt() != null && receipt.lastCountedAt().isAfter(cutoff)) return false;

        LocalDate day = now.atOffset(ZoneOffset.UTC).atZoneSameInstant(SEOUL).toLocalDate();
        if (!receipt.present()) {
            try {
                if (target == Target.POST) {
                    jdbc.update("INSERT INTO post_viewers (post_id, user_id, last_counted_at, last_viewed_on) VALUES (?, ?, ?, ?)",
                            contentId, userId, now, day);
                } else {
                    jdbc.update("INSERT INTO " + target.table + " (" + target.column + ", user_id, last_counted_at) VALUES (?, ?, ?)",
                            contentId, userId, now);
                }
                return true;
            } catch (DuplicateKeyException concurrentView) {
                // Use a current write below to check a row missing from our earlier snapshot.
            }
        }

        if (target == Target.POST) {
            // Older releases can insert a date-only receipt or advance its date after this migration.
            // For those writes, the latest possible view is the end of the recorded Seoul date.
            return jdbc.update("""
                    UPDATE post_viewers SET last_counted_at = ?, last_viewed_on = ?
                    WHERE post_id = ? AND user_id = ? AND
                    CASE WHEN last_counted_at IS NULL OR last_viewed_on > CAST(TIMESTAMPADD(HOUR, 9, last_counted_at) AS DATE)
                         THEN TIMESTAMPADD(MICROSECOND, -1, TIMESTAMPADD(HOUR, 15, CAST(last_viewed_on AS DATETIME)))
                         ELSE last_counted_at END <= ?
                    """, now, day, contentId, userId, cutoff) > 0;
        }
        String advance = "UPDATE " + target.table + " SET last_counted_at = ? WHERE " + target.column
                + " = ? AND user_id = ? AND last_counted_at <= ?";
        return jdbc.update(advance, now, contentId, userId, cutoff) > 0;
    }
}
