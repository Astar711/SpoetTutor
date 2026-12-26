CREATE TABLE resource_shift(
 id BIGINT PRIMARY KEY AUTO_INCREMENT, coach BIGINT NOT NULL, starts DATETIME NOT NULL, ends DATETIME NOT NULL,
 INDEX(coach,starts), CHECK(ends>starts));
CREATE TABLE course_price_history(
 id BIGINT PRIMARY KEY AUTO_INCREMENT, product BIGINT NOT NULL, operator_id BIGINT NOT NULL,
 before_price DECIMAL(14,2) NOT NULL, after_price DECIMAL(14,2) NOT NULL, reason VARCHAR(180) NOT NULL,
 created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3), INDEX(product,id));
ALTER TABLE finance_line ADD campus BIGINT;
