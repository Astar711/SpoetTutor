ALTER TABLE resource_coach ADD strict_shift TINYINT NOT NULL DEFAULT 0, ADD qualified_until DATETIME;
ALTER TABLE booking_slot MODIFY place VARCHAR(900), ADD protected_place TINYINT NOT NULL DEFAULT 0;
ALTER TABLE member_child ADD media_blocked TINYINT NOT NULL DEFAULT 0;
CREATE TABLE resource_qualification (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, coach BIGINT NOT NULL, operator_id BIGINT NOT NULL,
 strict_shift TINYINT NOT NULL, qualified_until DATETIME, reason VARCHAR(180) NOT NULL,
 created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(coach,id));
ALTER TABLE trade_order ADD INDEX(needs_check,id);

