-- Base and total remain exactly as booked. Do not invent an actor, date or a calculation for legacy bills.
ALTER TABLE finance_bill
  ADD revision INT NOT NULL DEFAULT 0,
  ADD line_through BIGINT NULL,
  ADD INDEX ix_bill_period (period,id),
  ADD INDEX ix_bill_coach (coach,id),
  ADD INDEX ix_bill_state (state,id);

ALTER TABLE finance_line
  ADD pay_mode VARCHAR(16) NULL,
  ADD basis DECIMAL(14,2) NULL,
  ADD rate DECIMAL(14,2) NULL,
  ADD INDEX ix_line_statement (coach,period,id),
  ADD INDEX ix_line_coach (coach,id),
  ADD INDEX ix_line_month (period,id);

CREATE TABLE finance_bill_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  bill BIGINT NOT NULL,
  revision INT NOT NULL,
  action VARCHAR(16) NOT NULL,
  state VARCHAR(16) NOT NULL,
  base DECIMAL(14,2) NOT NULL,
  total DECIMAL(14,2) NOT NULL,
  line_through BIGINT,
  operator_id BIGINT,
  note VARCHAR(160),
  created_at DATETIME(3),
  UNIQUE KEY uk_bill_revision (bill,revision),
  CONSTRAINT fk_bill_event FOREIGN KEY (bill) REFERENCES finance_bill(id)
);
INSERT INTO finance_bill_event(bill,revision,action,state,base,total,note)
SELECT id,0,'LEGACY',state,base,total,note FROM finance_bill;
