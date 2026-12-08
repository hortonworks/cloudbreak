-- // CB-33860 align version column default with the JPA @Version seed (0)
-- The @Version columns dropped insertable=false, so Hibernate now writes version=0 on every insert. The original
-- DEFAULT 1 was therefore dead for JPA writes and diverged from any non-JPA insert. Maintenance windows are not yet in
-- production (these tables are empty in shipped environments), so this only changes the backstop for future inserts.

ALTER TABLE maintenance_window_schedule ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE maintenance_window_task ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE maintenance_window_run ALTER COLUMN version SET DEFAULT 0;

-- //@UNDO

ALTER TABLE maintenance_window_schedule ALTER COLUMN version SET DEFAULT 1;
ALTER TABLE maintenance_window_task ALTER COLUMN version SET DEFAULT 1;
ALTER TABLE maintenance_window_run ALTER COLUMN version SET DEFAULT 1;
