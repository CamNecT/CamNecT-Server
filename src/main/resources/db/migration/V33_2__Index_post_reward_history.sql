CREATE INDEX idx_point_tx_post_source_type
    ON point_transaction (post_id, source_type, transaction_type);
