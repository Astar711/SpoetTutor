-- Preserve dormant coach identities from releases which removed the grant row.
INSERT INTO member_role(uid,kind,campus,granted,revision)
 SELECT c.id,'COACH',c.campus,0,1 FROM resource_coach c
 WHERE c.active=0 AND NOT EXISTS(SELECT 1 FROM member_role r WHERE r.uid=c.id AND r.kind='COACH');
ALTER TABLE trade_refund ADD attended INT NOT NULL DEFAULT 0, ADD INDEX(state,id);
ALTER TABLE trade_pass ADD INDEX(expires);
ALTER TABLE trade_order ADD INDEX(state,id);
ALTER TABLE booking_watch ADD INDEX(state,expires);
ALTER TABLE ops_event ADD delivered_at DATETIME, ADD INDEX(sent,delivered_at,retry_at);
UPDATE ops_event e JOIN ops_notice n ON n.id=e.id SET e.delivered_at=n.created_at;
ALTER TABLE ops_command ADD INDEX(created_at);
ALTER TABLE member_role ADD INDEX(kind,granted,uid);
CREATE TABLE ops_incident (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,job VARCHAR(30) NOT NULL,ref_id BIGINT NOT NULL,attempts INT NOT NULL DEFAULT 0,
 retry_at DATETIME NOT NULL,last_error VARCHAR(96), UNIQUE(job,ref_id),INDEX(retry_at));
