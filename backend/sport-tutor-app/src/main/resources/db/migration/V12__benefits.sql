ALTER TABLE course_product ADD venue_credit DECIMAL(12,2) NOT NULL DEFAULT 0, ADD eligible_venues VARCHAR(500), ADD eligible_grades VARCHAR(500);
ALTER TABLE trade_pass ADD venue_credit DECIMAL(12,2) NOT NULL DEFAULT 0, ADD eligible_venues VARCHAR(500), ADD eligible_grades VARCHAR(500);
CREATE TABLE marketing_offer(
 id BIGINT AUTO_INCREMENT PRIMARY KEY, product BIGINT NOT NULL, name VARCHAR(64) NOT NULL, price DECIMAL(12,2) NOT NULL,
 starts DATETIME NOT NULL, ends DATETIME NOT NULL, capacity INT NOT NULL, remaining INT NOT NULL, per_family INT NOT NULL,
 stackable TINYINT NOT NULL, active TINYINT NOT NULL DEFAULT 1, CHECK(remaining>=0 AND remaining<=capacity), INDEX(product,active,ends));
ALTER TABLE trade_order ADD offer_id BIGINT, ADD early_discount DECIMAL(12,2) NOT NULL DEFAULT 0, ADD offer_released TINYINT NOT NULL DEFAULT 0, ADD INDEX(offer_id,buyer,offer_released);
CREATE TABLE trade_extension(
 id BIGINT AUTO_INCREMENT PRIMARY KEY, pass_id BIGINT NOT NULL, owner BIGINT NOT NULL, days INT NOT NULL, reason VARCHAR(180) NOT NULL,
 state VARCHAR(20) NOT NULL DEFAULT 'REQUEST', created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 before_expiry DATETIME NOT NULL, after_expiry DATETIME, reviewer BIGINT, decision_note VARCHAR(180), decided_at DATETIME,
 INDEX(pass_id,state), INDEX(owner,id));
