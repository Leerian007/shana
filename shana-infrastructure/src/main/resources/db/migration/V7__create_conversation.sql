CREATE TABLE conversation
(
    id          VARCHAR(64) PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES shana_user (id),
    channel     VARCHAR(16) NOT NULL,
    external_id VARCHAR(64) NOT NULL,
    CONSTRAINT uq_conversation_channel_alias UNIQUE (channel, external_id),
    CONSTRAINT uq_conversation_id_owner UNIQUE (id, user_id),
    CONSTRAINT ck_conversation_channel CHECK (channel IN ('WEB', 'OPENAI', 'QQ'))
);

CREATE INDEX idx_conversation_owner ON conversation (user_id);

-- 旧记录未记录可信渠道，保留原始数据，只有核验归属后才登记会话。
