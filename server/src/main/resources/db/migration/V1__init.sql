-- YahdSell database. Times are epoch milliseconds (bigint). Money is whole cents (bigint).

CREATE TABLE users (
    id                      text PRIMARY KEY,
    email                   text NOT NULL,
    password_hash           text NOT NULL,
    display_name            text NOT NULL,
    bio                     text NOT NULL DEFAULT '',
    profile_pic_url         text,
    phone                   text,
    is_verified             boolean NOT NULL DEFAULT false,
    verification_requested  boolean NOT NULL DEFAULT false,
    -- 'user' or 'admin'. Only the server (or someone with database access) can change it.
    role                    text NOT NULL DEFAULT 'user',
    average_rating          double precision NOT NULL DEFAULT 0,
    rating_count            int NOT NULL DEFAULT 0,
    -- Raised on password change or account deletion so old sign-ins stop working.
    token_version           int NOT NULL DEFAULT 0,
    created_at              bigint NOT NULL,
    deleted_at              bigint
);
CREATE UNIQUE INDEX users_email_unique ON users (lower(email)) WHERE deleted_at IS NULL;

CREATE TABLE password_resets (
    id          text PRIMARY KEY,
    user_id     text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash   text NOT NULL,
    attempts    int NOT NULL DEFAULT 0,
    used        boolean NOT NULL DEFAULT false,
    expires_at  bigint NOT NULL,
    created_at  bigint NOT NULL
);
CREATE INDEX password_resets_user ON password_resets (user_id, created_at DESC);

CREATE TABLE products (
    id                      text PRIMARY KEY,
    seller_id               text NOT NULL REFERENCES users(id),
    name                    text NOT NULL,
    description             text NOT NULL DEFAULT '',
    price_cents             bigint NOT NULL,
    currency                text NOT NULL DEFAULT 'USD',
    category                text NOT NULL,
    condition               text NOT NULL,
    image_urls              text[] NOT NULL DEFAULT '{}',
    video_url               text,
    lat                     double precision,
    lng                     double precision,
    address                 text,
    status                  text NOT NULL,
    is_auction              boolean NOT NULL DEFAULT false,
    auction_starting_cents  bigint,
    auction_current_cents   bigint,
    auction_leader_id       text REFERENCES users(id),
    auction_ends_at         bigint,
    auction_closed          boolean NOT NULL DEFAULT false,
    is_featured             boolean NOT NULL DEFAULT false,
    featured_until          bigint,
    view_count              int NOT NULL DEFAULT 0,
    created_at              bigint NOT NULL,
    updated_at              bigint NOT NULL,
    bumped_at               bigint NOT NULL,
    expires_at              bigint
);
CREATE INDEX products_feed ON products (status, bumped_at DESC);
CREATE INDEX products_seller ON products (seller_id, created_at DESC);
CREATE INDEX products_geo ON products (lat, lng);
CREATE INDEX products_category ON products (category);

CREATE TABLE bids (
    id            text PRIMARY KEY,
    product_id    text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    bidder_id     text NOT NULL REFERENCES users(id),
    amount_cents  bigint NOT NULL,
    created_at    bigint NOT NULL
);
CREATE INDEX bids_product ON bids (product_id, amount_cents DESC);

CREATE TABLE offers (
    id            text PRIMARY KEY,
    product_id    text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    buyer_id      text NOT NULL REFERENCES users(id),
    amount_cents  bigint NOT NULL,
    message       text NOT NULL DEFAULT '',
    status        text NOT NULL DEFAULT 'pending',
    created_at    bigint NOT NULL,
    responded_at  bigint
);
CREATE INDEX offers_product ON offers (product_id, created_at DESC);
CREATE INDEX offers_buyer ON offers (buyer_id, created_at DESC);

CREATE TABLE wishlist (
    user_id     text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    product_id  text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    created_at  bigint NOT NULL,
    PRIMARY KEY (user_id, product_id)
);
CREATE INDEX wishlist_product ON wishlist (product_id);

CREATE TABLE saved_searches (
    id               text PRIMARY KEY,
    user_id          text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    query            text,
    category         text,
    condition        text,
    min_price_cents  bigint,
    max_price_cents  bigint,
    created_at       bigint NOT NULL
);
CREATE INDEX saved_searches_user ON saved_searches (user_id);

CREATE TABLE reviews (
    id           text PRIMARY KEY,
    seller_id    text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reviewer_id  text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    rating       int NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment      text NOT NULL DEFAULT '',
    created_at   bigint NOT NULL,
    UNIQUE (seller_id, reviewer_id)
);

CREATE TABLE follows (
    follower_id  text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    followee_id  text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at   bigint NOT NULL,
    PRIMARY KEY (follower_id, followee_id)
);
CREATE INDEX follows_followee ON follows (followee_id);

-- One conversation per pair of users. user_a < user_b.
CREATE TABLE chats (
    id             text PRIMARY KEY,
    user_a         text NOT NULL REFERENCES users(id),
    user_b         text NOT NULL REFERENCES users(id),
    product_id     text REFERENCES products(id) ON DELETE SET NULL,
    last_message   text NOT NULL DEFAULT '',
    last_activity  bigint NOT NULL,
    created_at     bigint NOT NULL,
    UNIQUE (user_a, user_b)
);
CREATE INDEX chats_user_a ON chats (user_a, last_activity DESC);
CREATE INDEX chats_user_b ON chats (user_b, last_activity DESC);

CREATE TABLE chat_reads (
    chat_id       text NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
    user_id       text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    last_read_at  bigint NOT NULL,
    PRIMARY KEY (chat_id, user_id)
);

CREATE TABLE messages (
    id          text PRIMARY KEY,
    chat_id     text NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
    sender_id   text NOT NULL REFERENCES users(id),
    type        text NOT NULL,
    text        text NOT NULL DEFAULT '',
    image_url   text,
    video_url   text,
    lat         double precision,
    lng         double precision,
    created_at  bigint NOT NULL
);
CREATE INDEX messages_chat ON messages (chat_id, created_at);

CREATE TABLE swaps (
    id                   text PRIMARY KEY,
    proposer_id          text NOT NULL REFERENCES users(id),
    proposer_product_id  text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    target_id            text NOT NULL REFERENCES users(id),
    target_product_id    text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    cash_top_up_cents    bigint,
    status               text NOT NULL DEFAULT 'pending',
    created_at           bigint NOT NULL,
    responded_at         bigint
);
CREATE INDEX swaps_proposer ON swaps (proposer_id, created_at DESC);
CREATE INDEX swaps_target ON swaps (target_id, created_at DESC);

CREATE TABLE notifications (
    id          text PRIMARY KEY,
    user_id     text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title       text NOT NULL,
    body        text NOT NULL,
    type        text NOT NULL,
    data_json   text NOT NULL DEFAULT '{}',
    is_read     boolean NOT NULL DEFAULT false,
    created_at  bigint NOT NULL
);
CREATE INDEX notifications_user ON notifications (user_id, created_at DESC);

CREATE TABLE push_tokens (
    token       text PRIMARY KEY,
    user_id     text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at  bigint NOT NULL
);
CREATE INDEX push_tokens_user ON push_tokens (user_id);

CREATE TABLE settings (
    key    text PRIMARY KEY,
    value  text NOT NULL
);

CREATE TABLE payments (
    id                 text PRIMARY KEY,
    user_id            text NOT NULL REFERENCES users(id),
    product_id         text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    purpose            text NOT NULL,
    amount_cents       bigint NOT NULL,
    currency           text NOT NULL,
    status             text NOT NULL DEFAULT 'pending',
    stripe_session_id  text,
    created_at         bigint NOT NULL,
    paid_at            bigint
);
CREATE INDEX payments_product ON payments (product_id);

CREATE TABLE reports (
    id           text PRIMARY KEY,
    product_id   text NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    reporter_id  text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reason       text NOT NULL,
    status       text NOT NULL DEFAULT 'open',
    created_at   bigint NOT NULL,
    resolved_at  bigint
);
CREATE INDEX reports_status ON reports (status, created_at DESC);
