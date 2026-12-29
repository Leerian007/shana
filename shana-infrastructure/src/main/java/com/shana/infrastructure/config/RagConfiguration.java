package com.shana.infrastructure.config;

import com.shana.infrastructure.persistence.PgVectorStore;
import com.shana.infrastructure.persistence.mapper.RagChunkMapper;
import com.shana.infrastructure.persistence.mapper.RagDocumentMapper;
import com.shana.model.EmbeddingClient;
import com.shana.rag.KnowledgeBase;
import com.shana.rag.KnowledgeBaseImpl;
import com.shana.rag.TextSplitter;
import com.shana.rag.store.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 知识库与向量存储共用 RAG 配置。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "shana.rag", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnProperty(prefix = "shana.rag", name = "store", havingValue = "pgvector", matchIfMissing = true)
public class RagConfiguration {

    @Bean
    VectorStore vectorStore(RagDocumentMapper documents, RagChunkMapper chunks) {
        return new PgVectorStore(documents, chunks);
    }

    @Bean
    TextSplitter textSplitter(@Value("${shana.rag.chunk.max-chars:800}") int maxChars,
                              @Value("${shana.rag.chunk.overlap-chars:120}") int overlapChars,
                              @Value("${shana.rag.chunk.min-chars:50}") int minChars) {
        return new TextSplitter(maxChars, overlapChars, minChars);
    }

    @Bean
    KnowledgeBase knowledgeBase(VectorStore vectorStore,
                                ObjectProvider<EmbeddingClient> embeddingClients,
                                TextSplitter textSplitter,
                                @Value("${shana.rag.top-k:4}") int topK,
                                @Value("${shana.rag.min-score:0.35}") double minScore) {
        return new KnowledgeBaseImpl(vectorStore, embeddingClients, textSplitter, topK, minScore);
    }
}
