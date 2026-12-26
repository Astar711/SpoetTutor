-- Exact name lookup and order history by student. Keep buyer/id and state/id from V5/V8.
ALTER TABLE member_child ADD INDEX idx_child_name_parent (name, parent);
ALTER TABLE trade_order ADD INDEX idx_order_child_id (child, id);
ALTER TABLE trade_order ADD INDEX idx_order_buyer_state_id (buyer, state, id);
ALTER TABLE trade_order ADD INDEX idx_order_created (created_at, id);
ALTER TABLE trade_refund ADD INDEX idx_refund_order_id (order_id, id);
