CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_location_points_device_timestamp_desc
    ON location_points (device_id, timestamp DESC);