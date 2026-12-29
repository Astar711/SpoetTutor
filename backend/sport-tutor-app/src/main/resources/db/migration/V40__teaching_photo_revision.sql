-- Business revision, independent of the encryption version. Existing photos start at zero.
ALTER TABLE teaching_record ADD COLUMN photo_revision BIGINT NOT NULL DEFAULT 0;
