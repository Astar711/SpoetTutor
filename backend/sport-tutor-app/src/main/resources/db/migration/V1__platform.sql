CREATE TABLE resource_campus (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(70) UNIQUE NOT NULL, address VARCHAR(180) NOT NULL, active TINYINT NOT NULL DEFAULT 1);
CREATE TABLE member_account (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, login VARCHAR(48) NOT NULL UNIQUE, hash VARCHAR(100) NOT NULL, name VARCHAR(64) NOT NULL,
 inviter BIGINT, enabled TINYINT NOT NULL DEFAULT 1, created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3));
CREATE TABLE member_role (
 uid BIGINT NOT NULL, kind VARCHAR(16) NOT NULL, campus BIGINT, PRIMARY KEY(uid,kind));
CREATE TABLE resource_coach (
 id BIGINT PRIMARY KEY, campus BIGINT NOT NULL, grade VARCHAR(30), specialty VARCHAR(120), base DECIMAL(14,2) NOT NULL,
 rate DECIMAL(14,2) NOT NULL, premium DECIMAL(14,2) NOT NULL, commission DECIMAL(5,2) NOT NULL, active TINYINT DEFAULT 1);
CREATE TABLE member_child (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, parent BIGINT NOT NULL, name VARCHAR(40) NOT NULL, goal VARCHAR(160),
 age INT, contact VARCHAR(80), caution VARCHAR(200), INDEX(parent));
CREATE TABLE resource_venue (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, campus BIGINT NOT NULL, name VARCHAR(80), fee DECIMAL(14,2) NOT NULL, capacity INT NOT NULL,
 opens INT DEFAULT 7, closes INT DEFAULT 22, active TINYINT DEFAULT 1, UNIQUE(campus,name));
CREATE TABLE course_product (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(80), sport VARCHAR(50), kind VARCHAR(20), price DECIMAL(14,2) NOT NULL, duration INT NOT NULL,
 units INT NOT NULL, valid_days INT, coach BIGINT, free_venue TINYINT DEFAULT 0, cancel_hours INT, hold_minutes INT, active TINYINT DEFAULT 1);
CREATE TABLE booking_request (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, child BIGINT NOT NULL, kind VARCHAR(20), detail VARCHAR(500), state VARCHAR(20) DEFAULT 'OPEN', INDEX(child));
CREATE TABLE booking_slot (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, product BIGINT NOT NULL, series_id BIGINT, coach BIGINT NOT NULL, venue BIGINT, campus BIGINT NOT NULL,
 starts DATETIME NOT NULL, ends DATETIME NOT NULL, capacity INT NOT NULL, minimum INT, deadline DATETIME, request_id BIGINT, place VARCHAR(150),
 status VARCHAR(16) DEFAULT 'OPEN', INDEX(coach,starts), INDEX(venue,starts), INDEX(series_id), INDEX(status,deadline));
CREATE TABLE marketing_campaign (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(60), discount DECIMAL(14,2), threshold DECIMAL(14,2),
 remaining INT NOT NULL, expires DATETIME, target BIGINT, product BIGINT, percent TINYINT DEFAULT 0, CHECK (remaining>=0));
CREATE TABLE marketing_coupon (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, owner BIGINT NOT NULL, campaign BIGINT NOT NULL, state VARCHAR(15) DEFAULT 'READY',
 UNIQUE(owner,campaign));
CREATE TABLE trade_order (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, code VARCHAR(40) UNIQUE NOT NULL, buyer BIGINT, child BIGINT, product BIGINT, title VARCHAR(100),
 total DECIMAL(14,2) NOT NULL, discount DECIMAL(14,2), venue_fee DECIMAL(14,2), refunded DECIMAL(14,2) DEFAULT 0,
 cancel_hours INT, state VARCHAR(20), expires DATETIME, coupon BIGINT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
 offline_by BIGINT, proof VARCHAR(160), promoter BIGINT, promo_pct DECIMAL(5,2) DEFAULT 0,
 INDEX(buyer,created_at),INDEX(state,expires), CHECK(total>=refunded AND refunded>=0));
CREATE TABLE trade_pass (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, origin BIGINT NOT NULL UNIQUE, child BIGINT, sport VARCHAR(50), duration INT, coach BIGINT, free_venue TINYINT,
 units INT NOT NULL, frozen INT DEFAULT 0, used INT DEFAULT 0, returned INT DEFAULT 0, reserved INT DEFAULT 0,
 expires DATETIME, INDEX(child), CHECK(frozen>=0 AND used>=0 AND returned>=0 AND reserved>=0 AND units>=used+frozen+returned+reserved));
CREATE TABLE booking_entry (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, slot BIGINT, child BIGINT, order_id BIGINT NOT NULL, pass_id BIGINT, makeup BIGINT,
 state VARCHAR(20), feedback VARCHAR(500), score INT, review VARCHAR(256), published TINYINT DEFAULT 0,
 INDEX(slot,state), INDEX(child,state),INDEX(order_id),INDEX(makeup));
CREATE TABLE trade_refund (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT, units INT, amount DECIMAL(14,2), reason VARCHAR(200), state VARCHAR(20), created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
 INDEX(order_id,state));
CREATE TABLE trade_cash (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id BIGINT, reference_id VARCHAR(80) UNIQUE, amount DECIMAL(14,2),
 channel VARCHAR(20), created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE trade_pass_log (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, pass_id BIGINT, order_id BIGINT, action VARCHAR(24), units INT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(pass_id));
CREATE TABLE teaching_record (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, child BIGINT, author BIGINT, kind VARCHAR(20), title VARCHAR(80), body VARCHAR(500),
 result DECIMAL(10,3), unit VARCHAR(12), photo MEDIUMBLOB, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(child,created_at));
CREATE TABLE finance_line (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, coach BIGINT, source VARCHAR(90) UNIQUE, amount DECIMAL(14,2), memo VARCHAR(200),
 period CHAR(7), created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(coach,period));
CREATE TABLE finance_bill (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, coach BIGINT, period CHAR(7), base DECIMAL(14,2), total DECIMAL(14,2), state VARCHAR(16),
 note VARCHAR(160), UNIQUE(coach,period));
CREATE TABLE ops_ticket (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, owner BIGINT, body VARCHAR(500), reply VARCHAR(500), created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE ops_command (
 uid BIGINT, nonce VARCHAR(64), op VARCHAR(40), response VARCHAR(500), created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(uid,nonce));
CREATE TABLE ops_event (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, recipient BIGINT, body VARCHAR(400), sent TINYINT DEFAULT 0,
 created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(sent,id));
CREATE TABLE ops_notice (
 id BIGINT PRIMARY KEY, recipient BIGINT, body VARCHAR(400), created_at DATETIME DEFAULT CURRENT_TIMESTAMP, INDEX(recipient,id));
CREATE TABLE ops_audit (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, uid BIGINT, kind VARCHAR(20), action VARCHAR(50), ref_id BIGINT, trace VARCHAR(50),
 created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
