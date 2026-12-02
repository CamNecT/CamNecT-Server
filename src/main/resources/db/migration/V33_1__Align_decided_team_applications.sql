-- Only reconcile decisions tied to the original recruitment owner and a single request.
UPDATE team_applications a
JOIN (
    SELECT q.recruitment_id, q.requester_id, MAX(q.receiver_id) AS receiver_id,
           MAX(CASE
               WHEN q.status = 'ACCEPTED' THEN 'APPROVED'
               WHEN q.status = 'CLOSED' AND t.request_id IS NOT NULL THEN 'APPROVED'
               WHEN q.status = 'REJECTED' THEN 'REJECTED'
           END) AS decision
    FROM coffee_chat_request q
    LEFT JOIN coffee_chat_thread t ON t.request_id = q.request_id
    WHERE q.request_type = 'TEAM_RECRUIT'
    GROUP BY q.recruitment_id, q.requester_id
    HAVING COUNT(*) = 1
) r ON r.recruitment_id = a.recruit_id AND r.requester_id = a.user_id
JOIN team_recruitments team ON team.recruit_id = a.recruit_id AND team.user_id = r.receiver_id
SET a.status = r.decision
WHERE a.status = 'REQUESTED' AND r.decision IS NOT NULL;
