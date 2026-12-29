package com.shana.application;

import com.shana.infrastructure.persistence.ArchivedRedisConversationMemory;
import com.shana.memory.ConversationArchive;
import com.shana.memory.LongTermMemory;
import com.shana.rag.KnowledgeBase;
import com.shana.memory.ConversationMemory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** Redis 热窗口与归档、长期记忆及 pgvector 可同时启用。 */
@ActiveProfiles("test")
@SpringBootTest(properties = {
        "shana.memory.store=redis",
        "shana.archive.enabled=true",
        "shana.long-term-memory.enabled=true",
        "shana.rag.enabled=true"
})
class RedisMemoryWiringTest {

    @Autowired
    private ConversationMemory conversationMemory;

    @Autowired
    private ConversationArchive archive;

    @Autowired
    private LongTermMemory longTermMemory;

    @Autowired
    private KnowledgeBase knowledgeBase;

    @Test
    @DisplayName("Redis、归档、长期记忆及 RAG 同时装配")
    void shouldWireRedisImplementation() {
        assertThat(conversationMemory).isInstanceOf(ArchivedRedisConversationMemory.class);
        assertThat(archive).isNotNull();
        assertThat(longTermMemory).isNotNull();
        assertThat(knowledgeBase).isNotNull();
    }
}
