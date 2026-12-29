CREATE TABLE shana_user
(
    id           BIGINT PRIMARY KEY,
    display_name VARCHAR(64) NOT NULL
);

INSERT INTO shana_user (id, display_name) VALUES (1, 'Owner');

CREATE TABLE user_identity
(
    channel     VARCHAR(16) NOT NULL,
    external_id VARCHAR(64) NOT NULL,
    user_id     BIGINT      NOT NULL REFERENCES shana_user (id),
    PRIMARY KEY (channel, external_id),
    CONSTRAINT ck_user_identity_channel CHECK (channel IN ('WEB', 'OPENAI', 'QQ'))
);
