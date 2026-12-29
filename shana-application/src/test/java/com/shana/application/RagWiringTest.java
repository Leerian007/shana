package com.shana.application;

import com.shana.common.exception.BusinessException;
import com.shana.rag.KnowledgeBase;
import com.shana.rag.TextSplitter;
import com.shana.rag.store.VectorStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 装配验证：内存对话窗口和 pgvector 知识库可独立启用。
 *
 * <p>本测试不需要真实数据库：DataSource 是懒建连的，Flyway 在 test profile 下关闭，
 * 所以只验证装配，不验证 SQL。
 *
 * <p>注意 {@code shana.embedding.api-key=} 这一行：<b>必须显式清空</b>。
 * 下面那个测试要验证的正是"没配 key 时的报错"，而 {@code application-secret.yml}
 * 会被 {@code spring.config.import} 加载（开发机上通常填了真实 key）。
 * 不清空的话，这个测试的通过与否取决于"跑测试的机器有没有配 key"——
 * 本地绿、CI 红，或者相反。测试不能依赖开发机的私有配置。
 */
@ActiveProfiles("test")
@SpringBootTest(properties = {
        "shana.rag.enabled=true",
        "shana.embedding.api-key="
})
class RagWiringTest {

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private KnowledgeBase knowledgeBase;

    @Autowired
    private TextSplitter textSplitter;

    @Test
    @DisplayName("保留内存对话窗口且关闭归档时，仍能装配知识库")
    void shouldWireKnowledgeBaseIndependentlyOfConversationStorage() {
        assertThat(vectorStore).isNotNull();
        assertThat(knowledgeBase).isNotNull();
        assertThat(textSplitter).isNotNull();
    }

    @Test
    @DisplayName("没有配置嵌入模型时，检索给出可读报错而不是 NPE")
    void shouldExplainMissingEmbeddingConfiguration() {
        // 测试环境没有 shana.embedding.api-key，适配器不会装配。
        // 此时知识库 Bean 仍然存在（入库/检索接口能进到业务逻辑里），
        // 但调用时会明确告诉使用者缺哪个配置——这比容器启动失败或空指针好得多
        assertThatThrownBy(() -> knowledgeBase.search("Flink checkpoint", 4))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未配置向量化模型");

        assertThatThrownBy(() -> knowledgeBase.ingest(
                new com.shana.rag.IngestCommand("标题", null, "正文内容")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未配置向量化模型");
    }
}
