-- One INSERT round trip per detected change is too slow for big analyses: ids come from a block-allocating
-- sequence (allocationSize 50 in DetectedChange) so Hibernate can batch the inserts.
CREATE SEQUENCE detected_changes_seq INCREMENT BY 50;
-- Hibernate's pooled optimizer hands out the 50 ids ending at the value it reads, so the first value read must
-- be MAX + 50 (ids MAX+1..MAX+50); an empty table gives 50 (ids 1..50)
SELECT setval('detected_changes_seq', (SELECT COALESCE(MAX(id), 0) + 50 FROM detected_changes), false);

-- foreign keys that deletes and joins go through
CREATE INDEX idx_runs_base_version ON analysis_runs(base_version_id);
CREATE INDEX idx_runs_head_version ON analysis_runs(head_version_id);
CREATE INDEX idx_api_keys_project ON api_keys(project_id);
