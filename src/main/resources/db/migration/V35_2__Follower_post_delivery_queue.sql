CREATE TABLE follower_post_deliveries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    post_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    message VARCHAR(255) NOT NULL,
    channel_key VARCHAR(64) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    available_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_follower_post_channel (post_id, recipient_id, channel_key),
    KEY idx_follower_post_due (available_at, id)
);
