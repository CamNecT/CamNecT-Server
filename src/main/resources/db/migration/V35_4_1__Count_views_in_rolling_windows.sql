-- All last_counted_at values are UTC wall times, independent of the MySQL session time zone.
-- Keep last_viewed_on and a nullable new column so the previous application can still write receipts.
ALTER TABLE post_viewers ADD COLUMN last_counted_at DATETIME(6) NULL;

-- A legacy Seoul date has no clock time. Use its last microsecond (15:00 UTC minus 1us),
-- capped at migration time for today's readers. The cumulative counter itself is never rewritten.
UPDATE post_viewers
SET last_counted_at = LEAST(
    UTC_TIMESTAMP(6),
    TIMESTAMPADD(MICROSECOND, -1, TIMESTAMPADD(HOUR, 15, CAST(last_viewed_on AS DATETIME)))
)
WHERE last_counted_at IS NULL;

CREATE TABLE activity_viewers (
    activity_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    last_counted_at DATETIME(6) NOT NULL,
    PRIMARY KEY (activity_id, user_id),
    FOREIGN KEY (activity_id) REFERENCES external_activities (activity_id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
);

CREATE TABLE recruitment_viewers (
    recruit_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    last_counted_at DATETIME(6) NOT NULL,
    PRIMARY KEY (recruit_id, user_id),
    FOREIGN KEY (recruit_id) REFERENCES team_recruitments (recruit_id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
);
