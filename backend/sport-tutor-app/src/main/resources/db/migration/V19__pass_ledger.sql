-- Existing events keep their original meaning. A missing reference/snapshot denotes legacy data.
ALTER TABLE trade_pass_log
  ADD operation_id BIGINT NULL,
  ADD available_after INT NULL,
  ADD settled_order BIGINT GENERATED ALWAYS AS
    (CASE WHEN action IN ('USE','UNFREEZE') THEN operation_id END) VIRTUAL,
  ADD UNIQUE INDEX uk_pass_operation (pass_id,action,operation_id),
  ADD UNIQUE INDEX uk_pass_settlement (pass_id,settled_order),
  ADD CONSTRAINT chk_pass_available_after CHECK (available_after IS NULL OR available_after >= 0);

-- Bind a reservation to its refund request. Older pending refunds have a NULL reference.
ALTER TABLE trade_pass
  ADD reserved_refund BIGINT NULL,
  ADD CONSTRAINT chk_reservation_link CHECK (reserved_refund IS NULL OR reserved > 0);

ALTER TABLE trade_extension
  ADD pending_pass BIGINT GENERATED ALWAYS AS
    (CASE WHEN state='REQUEST' THEN pass_id END) VIRTUAL,
  ADD UNIQUE INDEX uk_pass_pending_extension (pending_pass),
  ADD INDEX idx_extension_status (state,id),
  ADD INDEX idx_extension_owner_state (owner,state,id);
