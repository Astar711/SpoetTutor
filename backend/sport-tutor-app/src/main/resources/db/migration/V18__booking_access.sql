-- Data from older clients has turn_no=0 and keeps its existing (created_at,id) order.
ALTER TABLE booking_watch
  ADD turn_no BIGINT NOT NULL DEFAULT 0,
  ADD offered_slot BIGINT GENERATED ALWAYS AS (CASE WHEN state='OFFER' THEN slot END) VIRTUAL,
  ADD UNIQUE INDEX uk_watch_offer (offered_slot),
  ADD INDEX idx_watch_queue (slot,state,turn_no,created_at,id),
  ADD INDEX idx_watch_turn (slot,turn_no),
  ADD INDEX idx_watch_owner_time (owner,created_at,id);
ALTER TABLE booking_slot ADD INDEX idx_slot_product_time (product,starts,id);
ALTER TABLE resource_shift ADD INDEX idx_shift_time (starts,id);
ALTER TABLE resource_block ADD INDEX idx_block_time (active,starts,id);
