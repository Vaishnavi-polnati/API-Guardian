-- A usage of a whole endpoint, in any direction, has no direction: NULL means both (as in core's ConsumerUsage)
ALTER TABLE consumer_usages ALTER COLUMN direction DROP NOT NULL;

-- The V1 unique constraint treats NULL field_path values as distinct, so it deduplicates nothing for
-- whole-endpoint usages. Its generated name is long, so it is looked up (the table has no other unique constraint).
DO $$
DECLARE c text;
BEGIN
    SELECT conname INTO c FROM pg_constraint WHERE conrelid = 'consumer_usages'::regclass AND contype = 'u';
    IF c IS NOT NULL THEN
        EXECUTE format('ALTER TABLE consumer_usages DROP CONSTRAINT %I', c);
    END IF;
END $$;

-- rows the old constraint let through would block the new index: keep the oldest of each
DELETE FROM consumer_usages a USING consumer_usages b
WHERE a.id > b.id AND a.consumer_id = b.consumer_id AND a.http_method = b.http_method AND a.path = b.path
  AND COALESCE(a.direction, '') = COALESCE(b.direction, '')
  AND COALESCE(a.field_path, '') = COALESCE(b.field_path, '');

CREATE UNIQUE INDEX uq_consumer_usages ON consumer_usages
    (consumer_id, http_method, path, COALESCE(direction, ''), COALESCE(field_path, ''));
CREATE INDEX idx_consumers_project ON consumers(project_id);
CREATE INDEX idx_consumer_usages_consumer ON consumer_usages(consumer_id);
