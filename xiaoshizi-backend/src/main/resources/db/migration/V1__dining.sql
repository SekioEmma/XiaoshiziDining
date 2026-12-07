CREATE TABLE xsz_users (
    id VARCHAR(36) PRIMARY KEY,
    username VARCHAR(24) NOT NULL UNIQUE,
    nickname VARCHAR(20) NOT NULL,
    password_hash VARCHAR(255),
    school_subject_hash VARCHAR(64) UNIQUE,
    created_at_ms BIGINT NOT NULL,
    CHECK ((password_hash IS NOT NULL AND school_subject_hash IS NULL)
        OR (password_hash IS NULL AND school_subject_hash IS NOT NULL))
);

CREATE TABLE xsz_sessions (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL REFERENCES xsz_users(id) ON DELETE CASCADE,
    access_hash CHAR(64) NOT NULL UNIQUE,
    refresh_hash CHAR(64) NOT NULL UNIQUE,
    access_expiry_ms BIGINT NOT NULL,
    refresh_expiry_ms BIGINT NOT NULL
);

CREATE INDEX xsz_sessions_expiry ON xsz_sessions (refresh_expiry_ms);

CREATE TABLE xsz_canteens (
    id VARCHAR(24) PRIMARY KEY,
    campus VARCHAR(20) NOT NULL CHECK (campus IN ('TANGDAOWAN', 'GUZHENKOU')),
    name VARCHAR(32) NOT NULL,
    short_code VARCHAR(8) NOT NULL UNIQUE,
    floor_count INTEGER NOT NULL CHECK (floor_count > 0),
    sort_order INTEGER NOT NULL,
    aliases VARCHAR(120) NOT NULL, is_demo BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE xsz_stalls (
    id VARCHAR(64) PRIMARY KEY,
    canteen_id VARCHAR(24) NOT NULL REFERENCES xsz_canteens(id),
    floor INTEGER NOT NULL CHECK (floor > 0),
    window_number INTEGER NOT NULL CHECK (window_number > 0),
    index_code VARCHAR(24) NOT NULL UNIQUE,
    custom_name VARCHAR(40),
    UNIQUE (canteen_id, floor, window_number)
);

CREATE TABLE xsz_reviews (
    id VARCHAR(36) PRIMARY KEY,
    stall_id VARCHAR(64) NOT NULL REFERENCES xsz_stalls(id),
    author_id VARCHAR(36) NOT NULL REFERENCES xsz_users(id),
    rating INTEGER NOT NULL CHECK (rating BETWEEN 1 AND 5),
    content VARCHAR(500) NOT NULL,
    recommended_dish VARCHAR(30) NOT NULL,
    tags_json VARCHAR(256) NOT NULL,
    created_at_ms BIGINT NOT NULL,
    UNIQUE (stall_id, author_id)
);

CREATE INDEX xsz_reviews_stall_created ON xsz_reviews (stall_id, created_at_ms DESC, id);

CREATE TABLE xsz_review_likes (
    review_id VARCHAR(36) NOT NULL REFERENCES xsz_reviews(id) ON DELETE CASCADE,
    user_id VARCHAR(36) NOT NULL REFERENCES xsz_users(id),
    PRIMARY KEY (review_id, user_id)
);

CREATE TABLE xsz_review_tags (
    review_id VARCHAR(36) NOT NULL REFERENCES xsz_reviews(id) ON DELETE CASCADE,
    tag VARCHAR(10) NOT NULL,
    PRIMARY KEY (review_id, tag)
);
