CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA cleancharge;

CREATE TABLE cleancharge.demo_users (
    id UUID PRIMARY KEY,
    session_token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT demo_users_expiry_after_creation CHECK (expires_at > created_at)
);

CREATE TABLE cleancharge.chargers (
    id VARCHAR(80) PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    locality VARCHAR(100) NOT NULL,
    latitude NUMERIC(9, 6) NOT NULL,
    longitude NUMERIC(10, 6) NOT NULL,
    region_id SMALLINT NOT NULL,
    power_kw NUMERIC(6, 2) NOT NULL,
    connector VARCHAR(16) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT chargers_latitude_range CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT chargers_longitude_range CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT chargers_region_id_range CHECK (region_id BETWEEN 1 AND 14),
    CONSTRAINT chargers_positive_power CHECK (power_kw > 0),
    CONSTRAINT chargers_supported_connector CHECK (connector IN ('TYPE_2', 'CCS2'))
);

CREATE TABLE cleancharge.reservations (
    id UUID PRIMARY KEY,
    charger_id VARCHAR(80) NOT NULL,
    owner_id UUID NOT NULL,
    start_at TIMESTAMPTZ NOT NULL,
    end_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    status VARCHAR(16) NOT NULL,
    CONSTRAINT reservations_charger_fk FOREIGN KEY (charger_id)
        REFERENCES cleancharge.chargers (id),
    CONSTRAINT reservations_owner_fk FOREIGN KEY (owner_id)
        REFERENCES cleancharge.demo_users (id),
    CONSTRAINT reservations_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    CONSTRAINT reservations_positive_interval CHECK (end_at > start_at),
    CONSTRAINT reservations_duration_hours CHECK (
        EXTRACT(EPOCH FROM (end_at - start_at)) IN (3600, 7200, 10800, 14400, 18000, 21600)
    ),
    CONSTRAINT reservations_cancellation_consistent CHECK (
        (status = 'CONFIRMED' AND cancelled_at IS NULL)
        OR (status = 'CANCELLED' AND cancelled_at IS NOT NULL)
    ),
    CONSTRAINT no_overlap EXCLUDE USING gist (
        charger_id WITH =,
        tstzrange(start_at, end_at, '[)') WITH &&
    ) WHERE (status = 'CONFIRMED')
);

CREATE INDEX reservations_owner_start_idx
    ON cleancharge.reservations (owner_id, start_at, id);

CREATE INDEX reservations_charger_start_end_idx
    ON cleancharge.reservations (charger_id, start_at, end_at);
