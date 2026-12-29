package com.shana.application;

import com.shana.core.chat.ChatService;
import com.shana.memory.ConversationArchive;
import com.shana.memory.LongTermMemory;
import com.shana.rag.KnowledgeBase;
import com.shana.rag.store.VectorStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证关闭 RAG 后，归档和长期记忆仍然在场。 */
@ActiveProfiles("test")
@SpringBootTest(properties = {"shana.archive.enabled=true", "shana.long-term-memory.enabled=true"})
class RagAbsentWiringTest {

    @Autowired
    private ObjectProvider<KnowledgeBase> knowledgeBase;

    @Autowired
    private ObjectProvider<VectorStore> vectorStore;

    @Autowired
    private ChatService chatService;

    @Autowired
    private ConversationArchive archive;

    @Autowired
    private LongTermMemory longTermMemory;

    @Test
    @DisplayName("关闭 RAG 时没有知识库和向量存储")
    void shouldNotWireKnowledgeBaseWhenDisabled() {
        assertThat(knowledgeBase.getIfAvailable()).isNull();
        assertThat(vectorStore.getIfAvailable()).isNull();
    }

    @Test
    @DisplayName("没有知识库不影响问答服务装配")
    void shouldStillWireChatService() {
        assertThat(chatService).isNotNull();
        assertThat(archive).isNotNull();
        assertThat(longTermMemory).isNotNull();
    }
}
