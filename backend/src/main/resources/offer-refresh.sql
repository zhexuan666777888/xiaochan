-- 只新增表。原有库存、提醒、订阅和推送历史均保留。
CREATE TABLE IF NOT EXISTS offer_latest (
    offer_key varchar(64) PRIMARY KEY,
    location_id bigint NOT NULL,
    city_code int NOT NULL,
    store_type varchar(32) NOT NULL,
    unique_id varchar(255) NOT NULL,
    sku_id varchar(255) NOT NULL,
    name varchar(255) NOT NULL,
    sku_name varchar(100) NOT NULL,
    inventory int NOT NULL,
    first_seen_at bigint NOT NULL,
    requested_at bigint NOT NULL,
    confirmed_at bigint NOT NULL,
    changed_at bigint NOT NULL,
    price_key varchar(64) NOT NULL,
    activity_json text NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_offer_loc_type ON offer_latest(location_id, city_code, store_type, confirmed_at);
CREATE INDEX IF NOT EXISTS idx_offer_store ON offer_latest(unique_id, store_type, confirmed_at);
CREATE TABLE IF NOT EXISTS offer_price_history (
    offer_key varchar(64) NOT NULL, location_id bigint NOT NULL, observed_at bigint NOT NULL,
    sku_name varchar(100) NOT NULL, unique_id varchar(255) NOT NULL, store_type varchar(32) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_price_recorded ON offer_price_history(observed_at);
CREATE TABLE IF NOT EXISTS offer_refresh_mode (
    location_id bigint PRIMARY KEY, user_id int NOT NULL, mode_name varchar(16) NOT NULL
);
CREATE TABLE IF NOT EXISTS offer_refresh_log (
    location_id bigint NOT NULL, user_id int NOT NULL, source_name varchar(32) NOT NULL,
    attempted_at bigint NOT NULL, completed_at bigint NOT NULL, result_kind varchar(32) NOT NULL,
    row_count int NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_offer_log_time ON offer_refresh_log(completed_at);
CREATE INDEX IF NOT EXISTS idx_offer_log_scope ON offer_refresh_log(location_id, user_id, completed_at);
CREATE TABLE IF NOT EXISTS offer_daily (
    location_id bigint NOT NULL, user_id int NOT NULL, observed_day date NOT NULL,
    store_key varchar(64) NOT NULL, store_name varchar(255), best_cost decimal(14,2) NOT NULL,
    first_seen_at bigint NOT NULL, last_seen_at bigint NOT NULL, free_meal boolean NOT NULL,
    PRIMARY KEY (location_id, user_id, observed_day, store_key)
);
