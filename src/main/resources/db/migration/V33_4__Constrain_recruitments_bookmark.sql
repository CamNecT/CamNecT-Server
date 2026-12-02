-- Keep all legacy rows intact. Duplicates or missing owners must be reconciled before rollout.
ALTER TABLE recruitments_bookmark
    ADD CONSTRAINT uk_recruit_bookmark_recruit_user UNIQUE (recruit_id, user_id),
    ADD CONSTRAINT fk_recruit_bookmark_recruit FOREIGN KEY (recruit_id) REFERENCES team_recruitments (recruit_id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_recruit_bookmark_user FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE;
