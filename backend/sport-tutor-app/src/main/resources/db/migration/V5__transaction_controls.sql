ALTER TABLE trade_order ADD review_reason VARCHAR(180), ADD offline_method VARCHAR(16), ADD reviewed_by BIGINT,
 ADD submitted_at DATETIME, ADD checked_at DATETIME, ADD needs_check TINYINT NOT NULL DEFAULT 0, ADD check_note VARCHAR(180),
 ADD return_coupon TINYINT NOT NULL DEFAULT 1;
ALTER TABLE course_product ADD return_coupon TINYINT NOT NULL DEFAULT 1;
ALTER TABLE trade_refund ADD requested_by BIGINT, ADD decided_by BIGINT, ADD payout_by BIGINT,
 ADD verified_by BIGINT, ADD proof VARCHAR(150), ADD method VARCHAR(16), ADD checked_at DATETIME,
 ADD decision_note VARCHAR(180), ADD mandatory TINYINT NOT NULL DEFAULT 0;
CREATE TABLE trade_mock_channel (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, order_id BIGINT NOT NULL, reference_id VARCHAR(80) NOT NULL UNIQUE,
 amount DECIMAL(14,2) NOT NULL, scenario VARCHAR(16) NOT NULL, state VARCHAR(20) NOT NULL, due DATETIME(3) NOT NULL,
 resolution VARCHAR(180),created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3), INDEX(state,due), INDEX(order_id));
CREATE TABLE trade_review_log(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,order_id BIGINT NOT NULL,operator_id BIGINT NOT NULL,action VARCHAR(24) NOT NULL,
 proof VARCHAR(160),note VARCHAR(180),created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(order_id));
ALTER TABLE booking_entry ADD INDEX (child,slot,state);
ALTER TABLE trade_order ADD INDEX (buyer,id);
ALTER TABLE trade_cash ADD INDEX(order_id);
ALTER TABLE marketing_campaign ADD mode VARCHAR(16) NOT NULL DEFAULT 'MANUAL', ADD begins DATETIME, ADD campus BIGINT,
 ADD active TINYINT NOT NULL DEFAULT 1, ADD INDEX(mode,active,expires);
ALTER TABLE marketing_coupon ADD INDEX(campaign,state);
