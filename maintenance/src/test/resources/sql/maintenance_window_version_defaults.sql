-- Hibernate omits the @Version column from INSERT (insertable = false); Postgres applies DEFAULT 1 from the migration.
-- The H2 schema generated from the JPA entities is NOT NULL without a default, so mirror production before seeding rows
-- in @DataJpaTest repository tests.
ALTER TABLE maintenance_window_task ALTER COLUMN version SET DEFAULT 1;
ALTER TABLE maintenance_window_run ALTER COLUMN version SET DEFAULT 1;
