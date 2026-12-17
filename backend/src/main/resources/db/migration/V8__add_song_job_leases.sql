ALTER TABLE songs
    ADD COLUMN processing_started_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN processing_token VARCHAR(36),
    ADD COLUMN processing_attempts INTEGER NOT NULL DEFAULT 0;

UPDATE songs
SET processing_started_at = NOW()
WHERE status = 'PROCESSING';

CREATE INDEX idx_songs_status_processing_started_at
    ON songs (status, processing_started_at);
