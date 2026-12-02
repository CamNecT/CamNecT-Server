ALTER TABLE email_verification_tokens ADD COLUMN delivery_pending BOOLEAN NOT NULL DEFAULT FALSE;
