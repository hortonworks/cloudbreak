-- // CB-35258 Add version to dbstack
-- Migration SQL that makes the change goes here.

ALTER TABLE dbstack ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

-- //@UNDO
-- SQL to undo the change goes here.

ALTER TABLE dbstack DROP COLUMN IF EXISTS version;
