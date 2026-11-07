ALTER TABLE tracker_commands
    ADD COLUMN IF NOT EXISTS completed_at BIGINT;

UPDATE tracker_commands
SET completed_at = executed_at
WHERE status IN ('EXECUTED', 'FAILED')
  AND executed_at IS NOT NULL
  AND completed_at IS NULL;