CREATE TABLE ops_job_claim (
  job VARCHAR(30) NOT NULL,
  ref_id BIGINT NOT NULL,
  token CHAR(36) NOT NULL,
  expires DATETIME(3) NOT NULL,
  PRIMARY KEY (job, ref_id),
  INDEX (expires)
);
ALTER TABLE ops_event ADD revision INT NOT NULL DEFAULT 0;
