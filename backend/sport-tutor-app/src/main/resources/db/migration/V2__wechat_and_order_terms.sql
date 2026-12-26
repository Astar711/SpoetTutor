CREATE TABLE member_wechat(
 app_id VARCHAR(50) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 open_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 uid BIGINT NOT NULL, created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(app_id,open_id), UNIQUE(app_id,uid));
ALTER TABLE course_product ADD allow_partial TINYINT NOT NULL DEFAULT 1;
ALTER TABLE trade_order ADD allow_partial TINYINT NOT NULL DEFAULT 1;
ALTER TABLE ops_command ADD signature CHAR(64);
