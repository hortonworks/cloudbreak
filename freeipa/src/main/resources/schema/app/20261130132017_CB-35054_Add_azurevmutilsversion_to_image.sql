-- // CB-35054 Store the azure-vm-utils package version for FreeIPA images
-- Migration SQL that makes the change goes here.

ALTER TABLE image ADD COLUMN IF NOT EXISTS azurevmutilsversion varchar(255);
ALTER TABLE image_history ADD COLUMN IF NOT EXISTS azurevmutilsversion varchar(255);

-- //@UNDO
-- SQL to undo the change goes here.

ALTER TABLE image DROP COLUMN IF EXISTS azurevmutilsversion;
ALTER TABLE image_history DROP COLUMN IF EXISTS azurevmutilsversion;
