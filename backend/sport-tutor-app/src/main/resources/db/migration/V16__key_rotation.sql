ALTER TABLE member_key_check ADD active_version SMALLINT NOT NULL DEFAULT 1, ADD retiring_version SMALLINT, ADD retiring_proof VARCHAR(200), ADD rotated_at DATETIME;
CREATE TABLE member_key_history(
 version_no SMALLINT PRIMARY KEY, previous_no SMALLINT NOT NULL, started_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, completed_at DATETIME
);
ALTER TABLE member_child ADD INDEX(protected_data,id);
ALTER TABLE booking_slot ADD INDEX(protected_place,id);
ALTER TABLE teaching_record ADD INDEX(protected_photo,id);
