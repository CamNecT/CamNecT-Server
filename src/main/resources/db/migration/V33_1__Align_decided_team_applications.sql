-- Only reconcile uniquely matched historical decisions. Preserve ambiguous or pending rows for review.
UPDATE team_applications a
JOIN (
    SELECT recruitment_id, requester_id, MAX(CAST(status AS CHAR)) AS decision
    FROM coffee_chat_request
    WHERE request_type = 'TEAM_RECRUIT'
    GROUP BY recruitment_id, requester_id
    HAVING COUNT(*) = 1
) r ON r.recruitment_id = a.recruit_id AND r.requester_id = a.user_id
SET a.status = CASE r.decision WHEN 'ACCEPTED' THEN 'APPROVED' ELSE 'REJECTED' END
WHERE a.status = 'REQUESTED' AND r.decision IN ('ACCEPTED', 'REJECTED');
