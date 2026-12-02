ALTER TABLE email_verification_tokens
    ADD COLUMN delivery_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN next_delivery_at DATETIME(6) NULL,
    ADD INDEX idx_verification_mail_due (delivery_pending, next_delivery_at, id);
