CREATE TABLE devices (
 device_id text PRIMARY KEY, default_name text NOT NULL, custom_name text,
 last_seen_at timestamptz NOT NULL, battery_level integer CHECK (battery_level BETWEEN 0 AND 100)
);
CREATE TABLE locations (
 id uuid PRIMARY KEY, device_id text NOT NULL REFERENCES devices(device_id) ON DELETE CASCADE,
 latitude double precision NOT NULL CHECK (latitude BETWEEN -90 AND 90),
 longitude double precision NOT NULL CHECK (longitude BETWEEN -180 AND 180),
 accuracy real CHECK (accuracy >= 0), measured_at timestamptz NOT NULL,
 received_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX locations_history ON locations (device_id, measured_at DESC, id DESC);
CREATE INDEX locations_retention ON locations (measured_at);

