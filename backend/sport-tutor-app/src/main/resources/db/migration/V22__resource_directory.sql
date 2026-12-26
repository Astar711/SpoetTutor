ALTER TABLE resource_venue ADD revision INT NOT NULL DEFAULT 0,
    ADD INDEX idx_venue_campus_id(campus,id);
ALTER TABLE resource_coach ADD INDEX idx_coach_campus_id(campus,id);
ALTER TABLE booking_slot ADD INDEX idx_slot_coach_ends(coach,ends,status),
    ADD INDEX idx_slot_venue_ends(venue,ends,status);
