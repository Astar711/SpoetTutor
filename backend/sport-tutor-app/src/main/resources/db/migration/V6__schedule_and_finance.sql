ALTER TABLE resource_venue ADD shared TINYINT NOT NULL DEFAULT 0, ADD address VARCHAR(150);
ALTER TABLE resource_coach ADD buffer_minutes INT NOT NULL DEFAULT 0, ADD credentials VARCHAR(160),
 ADD pay_mode VARCHAR(16) NOT NULL DEFAULT 'LESSON', ADD revision INT NOT NULL DEFAULT 0;
CREATE TABLE resource_block (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,kind VARCHAR(16) NOT NULL,resource_id BIGINT NOT NULL,campus BIGINT NOT NULL,
 starts DATETIME NOT NULL, ends DATETIME NOT NULL,reason VARCHAR(150) NOT NULL,active TINYINT NOT NULL DEFAULT 1,
 INDEX(kind,resource_id,starts),CHECK(ends>starts));
CREATE TABLE booking_watch (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,slot BIGINT NOT NULL,child BIGINT NOT NULL,owner BIGINT NOT NULL,state VARCHAR(16) NOT NULL,
 created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),expires DATETIME,UNIQUE(slot,child),INDEX(slot,state,created_at),INDEX(owner,state));
ALTER TABLE booking_slot ADD INDEX(starts), ADD pay_mode VARCHAR(16), ADD pay_rate DECIMAL(14,2);
UPDATE booking_slot s JOIN resource_coach c ON c.id=s.coach SET s.pay_mode=c.pay_mode,s.pay_rate=c.rate;
ALTER TABLE booking_entry ADD fulfilled_at DATETIME, ADD value_served DECIMAL(14,2);
ALTER TABLE finance_line ADD operator_id BIGINT, ADD category VARCHAR(30), ADD proof VARCHAR(150),
 ADD reversed_by BIGINT, ADD expense_day DATE, ADD INDEX(period,campus);
CREATE TABLE finance_rate (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,coach BIGINT NOT NULL,base DECIMAL(14,2) NOT NULL,rate DECIMAL(14,2) NOT NULL,
 pay_mode VARCHAR(16) NOT NULL,commission DECIMAL(5,2) NOT NULL,starts DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
 operator_id BIGINT NOT NULL,reason VARCHAR(180), INDEX(coach,starts));
INSERT INTO finance_rate(coach,base,rate,pay_mode,commission,operator_id,starts,reason)
 SELECT id,base,rate,pay_mode,commission,0,'2000-01-01','期初基准' FROM resource_coach;
