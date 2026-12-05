CREATE TABLE username_recovery_mail (
    user_id BIGINT NOT NULL PRIMARY KEY,
    email_fingerprint VARCHAR(64) NOT NULL,
    requested_at DATETIME(6) NOT NULL,
    next_attempt_at DATETIME(6) NOT NULL,
    claim VARCHAR(36),
    delivered BIT NOT NULL,
    CONSTRAINT fk_recovery_mail_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX ix_recovery_due (next_attempt_at, user_id)
);
