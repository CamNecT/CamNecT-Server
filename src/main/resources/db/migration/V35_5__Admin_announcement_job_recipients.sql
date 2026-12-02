CREATE TABLE admin_announcement_jobs (
    job_key VARCHAR(64) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    total BIGINT NOT NULL,
    PRIMARY KEY (job_key)
);

CREATE TABLE admin_announcement_recipients (
    id BIGINT NOT NULL AUTO_INCREMENT,
    job_key VARCHAR(64) NOT NULL,
    recipient_id BIGINT NOT NULL,
    processed BOOLEAN NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_announcement_job_recipient (job_key, recipient_id),
    KEY idx_announcement_pending (job_key, processed, recipient_id),
    CONSTRAINT fk_announcement_recipient_job FOREIGN KEY (job_key) REFERENCES admin_announcement_jobs (job_key)
);
