ALTER TABLE marketing_campaign ADD revision INT NOT NULL DEFAULT 0;
ALTER TABLE marketing_offer ADD revision INT NOT NULL DEFAULT 0;
ALTER TABLE marketing_coupon ADD INDEX idx_coupon_owner_id(owner,id);
