ALTER TABLE conversation_summary
    ADD COLUMN user_id BIGINT,
    ADD CONSTRAINT fk_summary_owner FOREIGN KEY (conversation_id, user_id)
        REFERENCES conversation (id, user_id);

ALTER TABLE memory_fact
    ADD COLUMN user_id BIGINT,
    ADD CONSTRAINT fk_fact_owner FOREIGN KEY (conversation_id, user_id)
        REFERENCES conversation (id, user_id);

CREATE INDEX idx_memory_fact_owner_conversation
    ON memory_fact (user_id, conversation_id, id DESC);

-- user_id 为空的旧记忆保留归档，个人查询只读取带有明确归属的记录。
