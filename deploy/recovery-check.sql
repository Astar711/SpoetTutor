-- Read-only. First row counts violations. Subsequent rows form an ordered comparison ledger.
-- Compare with a separate, trusted, up-to-date reference. Never log or publish per-family hashes.
WITH closed AS (SELECT id FROM member_account WHERE lifecycle='CLOSED'),
kids AS (SELECT c.id FROM member_child c JOIN closed a ON c.parent=a.id)
SELECT
 (SELECT count(*) FROM member_closure r LEFT JOIN closed a ON a.id=r.uid
   WHERE r.state='CLOSED' AND (a.id IS NULL OR r.completed_at IS NULL))
 +(SELECT count(*) FROM member_account a JOIN closed x ON a.id=x.id
   WHERE a.enabled<>0 OR a.hash<>'!' OR a.login NOT LIKE '~%' OR a.inviter IS NOT NULL
      OR a.name<>_utf8mb4'已注销家庭'
      OR (SELECT count(*) FROM member_closure r WHERE r.uid=a.id AND r.state='CLOSED')<>1)
 +(SELECT count(*) FROM member_wechat w JOIN closed a ON a.id=w.uid)
 +(SELECT count(*) FROM member_role r JOIN closed a ON a.id=r.uid WHERE r.granted<>0)
 +(SELECT count(*) FROM member_child c JOIN kids k ON k.id=c.id WHERE c.name<>_utf8mb4'已注销学员'
    OR c.age IS NOT NULL OR c.contact IS NOT NULL OR c.caution IS NOT NULL OR c.grade IS NOT NULL
    OR c.foundation IS NOT NULL OR c.goal IS NOT NULL OR c.share_caution<>0 OR c.media_blocked<>1)
 +(SELECT count(*) FROM member_guardian WHERE (child IN (SELECT id FROM kids) OR guardian IN (SELECT id FROM closed))
     AND (state<>'REVOKED' OR allow_media<>0))
 +(SELECT count(*) FROM teaching_correction t JOIN booking_entry b ON b.id=t.entry_id
    JOIN kids k ON k.id=b.child WHERE t.reason<>'')
 +(SELECT count(*) FROM teaching_record t JOIN kids k ON k.id=t.child)
 +(SELECT count(*) FROM teaching_assignment t JOIN kids k ON k.id=t.child)
 +(SELECT count(*) FROM booking_request r JOIN kids k ON k.id=r.child WHERE r.detail<>'')
 +(SELECT count(*) FROM booking_slot s JOIN booking_request r ON r.id=s.request_id JOIN kids k ON k.id=r.child WHERE s.place IS NOT NULL)
 +(SELECT count(*) FROM booking_entry b JOIN kids k ON k.id=b.child
    WHERE b.feedback IS NOT NULL OR b.review IS NOT NULL OR b.score IS NOT NULL OR b.published<>0)
 +(SELECT count(*) FROM ops_ticket t JOIN closed a ON a.id=t.owner WHERE t.body<>'' OR t.reply IS NOT NULL)
 +(SELECT count(*) FROM ops_followup f JOIN ops_ticket t ON t.id=f.ticket JOIN closed a ON a.id=t.owner)
 +(SELECT count(*) FROM ops_command c JOIN closed a ON a.id=c.uid)
 +(SELECT count(*) FROM ops_event e JOIN closed a ON a.id=e.recipient)
 +(SELECT count(*) FROM ops_notice n JOIN closed a ON a.id=n.recipient)
 +(SELECT count(*) FROM trade_refund r JOIN trade_order o ON o.id=r.order_id JOIN closed a ON a.id=o.buyer
    WHERE r.reason<>'' OR r.decision_note IS NOT NULL)
 +(SELECT count(*) FROM trade_extension e JOIN closed a ON a.id=e.owner WHERE e.reason<>'' OR e.decision_note IS NOT NULL)
 +(SELECT count(*) FROM ops_audit x JOIN closed a ON a.id=x.uid WHERE x.reason IS NOT NULL)
 +(SELECT count(*)<>1 FROM member_key_check WHERE id=1 AND retiring_version IS NULL AND retiring_proof IS NULL);
SELECT sha2(concat_ws('|',id,uid,completed_at),256) FROM member_closure WHERE state='CLOSED' ORDER BY id;
