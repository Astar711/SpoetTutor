-- Only redundant outbox payloads may be retired. Deduplication and inbox rows remain.
alter table ops_event add redacted_at datetime(3) null,
 add index ix_event_retention(sent,redacted_at,delivered_at,id);
