CREATE TABLE ops_signal (
 metric VARCHAR(32) PRIMARY KEY, title VARCHAR(64) NOT NULL, threshold_value INT NOT NULL, observed BIGINT, sampled_at DATETIME, active_alert BIGINT,
 revision INT NOT NULL DEFAULT 0, CHECK(threshold_value>0));
INSERT INTO ops_signal(metric,title,threshold_value) VALUES
 ('event_pending','未投递消息数',100),('event_age','最老未投递秒数',180),('event_exhausted','耗尽重试消息数',1),
 ('job_errors','后台任务异常数',1),('payment_exception','待核对收款数',1),('refund_age','最早待处理退款秒数',86400);
CREATE TABLE ops_alert (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, metric VARCHAR(32) NOT NULL, observed BIGINT NOT NULL, threshold_value INT NOT NULL, state VARCHAR(20) NOT NULL DEFAULT 'OPEN',
 opened_at DATETIME DEFAULT CURRENT_TIMESTAMP, acknowledged_by BIGINT, acknowledged_at DATETIME, note VARCHAR(180), resolved_at DATETIME, INDEX(metric,id));
ALTER TABLE ops_event ADD INDEX(sent,created_at);
ALTER TABLE trade_refund ADD INDEX(state,created_at);
