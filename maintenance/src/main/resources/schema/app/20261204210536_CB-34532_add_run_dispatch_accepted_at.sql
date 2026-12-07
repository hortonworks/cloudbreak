-- // CB-34532 record when a submitter accepted a maintenance window run dispatch
-- Lets the run reconciler tell a RUNNING row orphaned before the submitter answered (dispatch_accepted_at IS NULL)
-- apart from one the submitter accepted and is still executing.

ALTER TABLE maintenance_window_run
    ADD COLUMN IF NOT EXISTS dispatch_accepted_at BIGINT;

-- Runs already RUNNING when this ships cannot tell whether the submitter accepted them. Treat them as accepted at their last
-- update, so the reconciler applies the accepted-run timeout instead of failing them as unacknowledged.
UPDATE maintenance_window_run
    SET dispatch_accepted_at = updated_at
    WHERE status = 'RUNNING' AND dispatch_accepted_at IS NULL;

-- //@UNDO

ALTER TABLE maintenance_window_run
    DROP COLUMN IF EXISTS dispatch_accepted_at;
