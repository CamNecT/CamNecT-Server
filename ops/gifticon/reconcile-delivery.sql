UPDATE gifticon_export_batches
SET delivery_status = CASE WHEN @verdict = 'ACCEPTED' THEN 'SUBMITTED' ELSE 'READY' END,
    submitted_at = CASE WHEN @verdict = 'ACCEPTED' THEN CURRENT_TIMESTAMP ELSE NULL END,
    next_attempt_at = CASE WHEN @verdict = 'NOT_SENT' THEN CURRENT_TIMESTAMP ELSE NULL END,
    last_error = CASE WHEN @verdict = 'NOT_SENT' THEN 'MANUALLY_CONFIRMED_NOT_SENT' ELSE NULL END,
    updated_at = CURRENT_TIMESTAMP
WHERE export_batch_id = @batch_id
  AND delivery_status = 'SENDING'
  AND delivery_attempt_count = @attempt_count
  AND last_attempt_at = @last_attempt_at
  AND @verdict IN ('ACCEPTED', 'NOT_SENT');
