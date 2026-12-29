-- Only read the disposable lab, after load. uid 5 is the first synthetic family.
SET @buyer=5;
SELECT 'shape', (SELECT COUNT(*) FROM trade_order), (SELECT COUNT(*) FROM ops_notice), (SELECT COUNT(*) FROM trade_pass);
EXPLAIN ANALYZE SELECT n.*,r.uid IS NOT NULL seen FROM ops_notice n LEFT JOIN ops_read_notice r ON r.uid=@buyer AND r.notice=n.id WHERE recipient IN(0,@buyer) ORDER BY id DESC LIMIT 50;
EXPLAIN ANALYZE SELECT n.*,r.uid IS NOT NULL seen FROM
 ((SELECT id FROM ops_notice WHERE recipient=0 ORDER BY id DESC LIMIT 50)
 UNION ALL (SELECT id FROM ops_notice WHERE recipient=@buyer ORDER BY id DESC LIMIT 50)) recent
 JOIN ops_notice n ON n.id=recent.id LEFT JOIN ops_read_notice r ON r.uid=@buyer AND r.notice=n.id ORDER BY n.id DESC LIMIT 50;
EXPLAIN ANALYZE SELECT p.*,o.title,o.total,c.name student,units-used-frozen-returned-reserved available
 FROM trade_pass p JOIN trade_order o ON o.id=p.origin JOIN member_child c ON c.id=p.child WHERE c.parent=@buyer ORDER BY p.id DESC LIMIT 300;
EXPLAIN ANALYZE SELECT o.id,o.buyer,o.code,o.title,o.total,o.offer_id,o.early_discount,o.venue_fee,o.discount,o.refunded,o.state,o.expires,o.created_at,o.cancel_hours,c.name student,o.review_reason,
 (SELECT t.state FROM trade_channel_task t WHERE t.reference_id=concat('PAY-',o.id)) pay_task,
 (SELECT m.state FROM trade_mock_channel m WHERE m.order_id=o.id ORDER BY m.id DESC LIMIT 1) last_receipt,
 CASE WHEN o.state='PENDING' THEN (SELECT m.state FROM trade_mock_channel m WHERE m.order_id=o.id
   AND m.state IN ('CAPTURED','EXCEPTION') ORDER BY m.id DESC LIMIT 1) END open_receipt
 FROM trade_order o JOIN member_child c ON c.id=o.child WHERE o.buyer=@buyer ORDER BY o.id DESC LIMIT 300;
EXPLAIN ANALYZE SELECT COUNT(*) FROM trade_order WHERE needs_check=1;
EXPLAIN ANALYZE SELECT id FROM ops_event WHERE sent=0 AND retry_at<=now() AND attempts<6 ORDER BY retry_at,id LIMIT 40;
