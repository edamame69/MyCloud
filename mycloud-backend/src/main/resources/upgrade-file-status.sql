-- Hibernate adds columns but does not widen the existing enum check on upgrade.
DO $$
BEGIN
    IF to_regclass('files') IS NOT NULL THEN
        ALTER TABLE files ADD COLUMN IF NOT EXISTS lock_version bigint NOT NULL DEFAULT 0;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conrelid = to_regclass('files')
          AND conname = 'files_status_check'
          AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%''PENDING''%'
          AND (
              pg_get_constraintdef(oid) NOT LIKE '%''UPLOADING''%'
              OR pg_get_constraintdef(oid) NOT LIKE '%''FAILED''%'
          )
    ) THEN
        ALTER TABLE files DROP CONSTRAINT files_status_check,
            ADD CONSTRAINT files_status_check CHECK (status IN ('PENDING', 'UPLOADING', 'READY', 'FAILED'));
    END IF;
END
$$;
