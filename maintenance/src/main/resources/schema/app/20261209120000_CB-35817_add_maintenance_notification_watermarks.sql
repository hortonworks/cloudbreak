-- // CB-35817 add maintenance notification watermarks on maintenance_window_schedule
-- Window start (epoch millis) of the last occurrence for which the upcoming notice / the window summary was sent.
-- Written only by the notification job with a monotonic UPDATE, never by schedule edits.

ALTER TABLE maintenance_window_schedule
    ADD COLUMN IF NOT EXISTS last_upcoming_notification_window_start BIGINT;

ALTER TABLE maintenance_window_schedule
    ADD COLUMN IF NOT EXISTS last_digest_notification_window_start BIGINT;

CREATE INDEX IF NOT EXISTS maintenance_window_run_window_end
    ON maintenance_window_run (window_end);

CREATE INDEX IF NOT EXISTS maintenance_window_run_schedule_window_start
    ON maintenance_window_run (maintenance_schedule_id, window_start);

-- //@UNDO

DROP INDEX IF EXISTS maintenance_window_run_schedule_window_start;

DROP INDEX IF EXISTS maintenance_window_run_window_end;

ALTER TABLE maintenance_window_schedule
    DROP COLUMN IF EXISTS last_digest_notification_window_start;

ALTER TABLE maintenance_window_schedule
    DROP COLUMN IF EXISTS last_upcoming_notification_window_start;
