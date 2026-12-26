ALTER TABLE member_account ADD lifecycle VARCHAR(12) NOT NULL DEFAULT 'ACTIVE',
 ADD CONSTRAINT ck_closed_disabled CHECK (lifecycle IN ('ACTIVE','CLOSING','CLOSED') AND (lifecycle<>'CLOSED' OR enabled=0));
CREATE TABLE member_closure (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, uid BIGINT NOT NULL,
 state VARCHAR(16) NOT NULL DEFAULT 'REQUEST', requested_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 eligible_at DATETIME NOT NULL, completed_at DATETIME, operator_id BIGINT, decision VARCHAR(32),
 pending_uid BIGINT GENERATED ALWAYS AS (IF(state='REQUEST',uid,NULL)) STORED,
 UNIQUE(pending_uid), INDEX(uid,id), INDEX(state,eligible_at));
ALTER TABLE ops_event ADD INDEX(recipient,id);
ALTER TABLE ops_ticket ADD INDEX(owner,id);
ALTER TABLE ops_audit ADD INDEX(uid,id);
