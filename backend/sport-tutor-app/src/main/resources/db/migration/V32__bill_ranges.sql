-- Read-only statement comparison is bounded by channel and platform posting time.
create index ix_cash_channel_time on trade_cash(channel,created_at,id);
