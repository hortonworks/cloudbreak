-- // CB-35054 Increase the size of the image name column to fit Azure Compute Gallery image IDs
-- Migration SQL that makes the change goes here.

ALTER TABLE image ALTER COLUMN imagename TYPE varchar(512);
ALTER TABLE image_history ALTER COLUMN imagename TYPE varchar(512);

-- //@UNDO
-- SQL to undo the change goes here.

ALTER TABLE image_history ALTER COLUMN imagename TYPE varchar(255);
ALTER TABLE image ALTER COLUMN imagename TYPE varchar(255);
