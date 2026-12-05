CREATE TABLE document_review_mail (
    submission_id BIGINT NOT NULL PRIMARY KEY,
    recipient_digest VARCHAR(64) NOT NULL,
    decision VARCHAR(10) NOT NULL,
    attempts INT NOT NULL,
    available_at DATETIME(6) NOT NULL,
    INDEX idx_review_mail_due (available_at, submission_id)
) ENGINE=InnoDB;
