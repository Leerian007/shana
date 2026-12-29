package com.shana.infrastructure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shana.infrastructure.persistence.ArchivedRedisConversationMemory;
import com.shana.infrastructure.persistence.JdbcConversationMemory;
import com.shana.infrastructure.persistence.RedisConversationMemory;
import com.shana.memory.ConversationArchive;
import com.shana.memory.ConversationMemory;
import com.shana.memory.InMemoryConversationMemory;
import com.shana.model.ChatMessage;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class ConversationMemoryConfiguration {

    @Bean
    ConversationMemory conversationMemory(
            @Value("${shana.memory.store:jdbc}") String store,
            @Value("${shana.memory.max-messages:20}") int maxMessages,
            @Value("${shana.memory.ttl:24h}") Duration ttl,
            ObjectProvider<ConversationArchive> archives,
            ObjectProvider<StringRedisTemplate> redis,
            ObjectMapper json) {
        ConversationArchive archive = archives.getIfAvailable();
        return switch (store) {
            case "jdbc" -> {
                if (archive == null) {
                    throw new IllegalStateException("shana.memory.store=jdbc 需要启用 shana.archive.enabled");
                }
                yield new JdbcConversationMemory(archive, maxMessages);
            }
            case "redis" -> archive == null
                    ? new RedisConversationMemory(redis.getObject(), json, maxMessages, ttl)
                    : new ArchivedRedisConversationMemory(archive, redis.getObject(), json, maxMessages, ttl);
            case "memory" -> localWindow(archive, maxMessages);
            default -> throw new IllegalArgumentException("未知的 shana.memory.store: " + store);
        };
    }

    private static ConversationMemory localWindow(ConversationArchive archive, int maxMessages) {
        if (archive == null) {
            return new InMemoryConversationMemory(maxMessages);
        }
        return new InMemoryConversationMemory(maxMessages) {
            @Override
            public void append(String conversationId, ChatMessage message) {
                archive.append(conversationId, message);
                super.append(conversationId, message);
            }
        };
    }
}
