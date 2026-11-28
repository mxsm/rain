ALTER TABLE rain_worker_registry_lock ADD COLUMN layout_key varchar(128);
ALTER TABLE rain_worker ADD COLUMN reserved_through bigint NOT NULL DEFAULT -1;
