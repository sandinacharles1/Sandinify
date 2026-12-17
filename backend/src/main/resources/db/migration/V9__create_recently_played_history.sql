CREATE TABLE recently_played (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    song_id BIGINT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    last_played_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_recently_played PRIMARY KEY (user_id, song_id)
);

CREATE INDEX idx_recently_played_user_order
    ON recently_played (user_id, last_played_at DESC, song_id DESC);

CREATE TABLE recently_played_deletions (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    song_id BIGINT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    deleted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_recently_played_deletions PRIMARY KEY (user_id, song_id)
);

CREATE TABLE recently_played_outbox (
    id UUID PRIMARY KEY,
    event_type VARCHAR(16) NOT NULL
        CHECK (event_type IN ('PLAYED', 'REMOVED')),
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    song_id BIGINT NOT NULL REFERENCES songs(id) ON DELETE CASCADE,
    event_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMP WITH TIME ZONE,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    locked_until TIMESTAMP WITH TIME ZONE,
    lock_token UUID,
    last_error VARCHAR(1000),
    CONSTRAINT ck_recently_played_outbox_lock
        CHECK ((locked_until IS NULL) = (lock_token IS NULL)),
    CONSTRAINT ck_recently_played_outbox_processed_unlocked
        CHECK (processed_at IS NULL OR (locked_until IS NULL AND lock_token IS NULL))
);

CREATE INDEX idx_recently_played_outbox_pending
    ON recently_played_outbox (next_attempt_at, locked_until, created_at)
    WHERE processed_at IS NULL;
