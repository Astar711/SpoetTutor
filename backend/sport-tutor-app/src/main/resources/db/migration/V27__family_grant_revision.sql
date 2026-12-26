-- The guardian row is reused when a household re-invites a former guardian.
ALTER TABLE member_guardian ADD revision INT NOT NULL DEFAULT 0;
