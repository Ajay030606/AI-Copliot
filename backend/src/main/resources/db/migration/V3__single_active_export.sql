UPDATE export_jobs SET status = 'FAILED', error = 'Interrupted by server restart' WHERE status IN ('QUEUED', 'RUNNING');
CREATE UNIQUE INDEX ux_export_jobs_active ON export_jobs (project_id) WHERE status IN ('QUEUED', 'RUNNING');
