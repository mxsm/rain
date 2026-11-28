CREATE TABLE rain_worker_registry_lock (
    id integer PRIMARY KEY
);
INSERT INTO rain_worker_registry_lock (id) VALUES (1);

CREATE TABLE rain_worker (
    worker_id bigint PRIMARY KEY,
    node_key varchar(200) CHARACTER SET ascii COLLATE ascii_bin UNIQUE,
    owner_id varchar(36),
    lease_until_ms bigint NOT NULL DEFAULT 0
);

INSERT INTO rain_worker (worker_id, node_key)
SELECT id, CONCAT('legacy:', host_name, ':', port) FROM mxsm_snowfalke_node;
