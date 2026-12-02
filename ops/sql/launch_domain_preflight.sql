-- Run on the target database before applying V33.1 through V33.8.
-- Check duplicates, orphan rows and invalid token owners before enabling the constraints.
SELECT 'team_applications' AS source_table, a.recruit_id, a.user_id, COUNT(*) AS row_count
FROM team_applications a GROUP BY a.recruit_id, a.user_id HAVING COUNT(*) > 1
UNION ALL
SELECT 'recruitments_bookmark', b.recruit_id, b.user_id, COUNT(*)
FROM recruitments_bookmark b GROUP BY b.recruit_id, b.user_id HAVING COUNT(*) > 1;

SELECT 'team_applications' AS source_table, a.recruit_id, a.user_id
FROM team_applications a
LEFT JOIN team_recruitments r ON r.recruit_id = a.recruit_id
LEFT JOIN users u ON u.user_id = a.user_id
WHERE r.recruit_id IS NULL OR u.user_id IS NULL
UNION ALL
SELECT 'recruitments_bookmark', b.recruit_id, b.user_id
FROM recruitments_bookmark b
LEFT JOIN team_recruitments r ON r.recruit_id = b.recruit_id
LEFT JOIN users u ON u.user_id = b.user_id
WHERE r.recruit_id IS NULL OR u.user_id IS NULL;

SELECT user_id, COUNT(*) AS invalid_devices FROM push_devices
WHERE (enabled = 1 AND (active_fcm_token IS NULL OR active_fcm_token <> fcm_token))
   OR (enabled = 0 AND active_fcm_token IS NOT NULL)
GROUP BY user_id;

-- Compare these historical cases with the original moderation record before resolving them.
SELECT c.case_id, c.target_type, c.target_id, c.status, pen.penalty_type, pen.created_at AS penalty_created_at
FROM report_case c JOIN user_report_penalty pen ON pen.case_id = c.case_id
WHERE c.status = 'RECEIVED'
ORDER BY c.case_id;

-- V33.1 leaves these ambiguous applications available for individual review.
SELECT a.recruit_id, a.user_id, COUNT(q.request_id) AS matching_requests
FROM team_applications a
JOIN team_recruitments r ON r.recruit_id = a.recruit_id
LEFT JOIN coffee_chat_request q ON q.recruitment_id = a.recruit_id
    AND q.requester_id = a.user_id AND q.request_type = 'TEAM_RECRUIT'
LEFT JOIN coffee_chat_thread t ON t.request_id = q.request_id
WHERE a.status = 'REQUESTED'
GROUP BY a.recruit_id, a.user_id, r.user_id
HAVING COUNT(q.request_id) <> 1 OR MAX(q.receiver_id) <> MAX(r.user_id)
    OR (MAX(CAST(q.status AS CHAR)) = 'CLOSED' AND COUNT(t.request_id) = 0);
