CREATE TABLE pay_entry (
 reference_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 order_id BIGINT NOT NULL,
 cents BIGINT NOT NULL CHECK(cents>0),
 returned BIGINT NOT NULL DEFAULT 0,
 CHECK(returned>=0 AND returned<=cents),
 delivered BOOLEAN NOT NULL DEFAULT FALSE,
 attempts INT NOT NULL DEFAULT 0,
 due DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 INDEX idx_pending(delivered,due,reference_id)
);
CREATE TABLE pay_nonce (
 nonce CHAR(47) CHARACTER SET ascii PRIMARY KEY,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_expire(created_at)
);
