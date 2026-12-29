package com.shana.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shana.memory.ArchiveMessage;
import com.shana.memory.ConversationArchive;
import com.shana.memory.ConversationMemory;
import com.shana.model.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Redis 缓存近期消息，PostgreSQL 持久化消息并提供游标。 */
public final class ArchivedRedisConversationMemory implements ConversationMemory {

    private static final Logger log = LoggerFactory.getLogger(ArchivedRedisConversationMemory.class);

    private final ConversationArchive archive;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final int maxMessages;
    private final Duration ttl;

    public ArchivedRedisConversationMemory(ConversationArchive archive, StringRedisTemplate redis,
                                          ObjectMapper json, int maxMessages, Duration ttl) {
        if (maxMessages <= 0 || maxMessages == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("shana.memory.max-messages 必须为正数且小于整数上限");
        }
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("shana.memory.ttl 必须大于 0");
        }
        this.archive = archive;
        this.redis = redis;
        this.json = json;
        this.maxMessages = maxMessages;
        this.ttl = ttl;
    }

    @Override
    public void append(String conversationId, ChatMessage message) {
        archive.append(conversationId, message);
    }

    @Override
    public List<ChatMessage> history(String conversationId) {
        String key = cacheKey(conversationId);
        Window cached;
        try {
            cached = readWindow(key);
        } catch (DataAccessException e) {
            log.debug("读取 Redis 对话窗口失败，回源 PostgreSQL: type={}", e.getClass().getSimpleName());
            return archive.recent(conversationId, maxMessages).stream().map(ArchiveMessage::message).toList();
        }
        if (cached == null) {
            return restore(conversationId, key);
        }

        // 查询包含缓存游标本身。游标已被清理或缓存落后超过一个窗口时，直接回源最近消息。
        List<ArchiveMessage> tail = archive.after(conversationId, cached.lastId() - 1, maxMessages + 1);
        if (tail.isEmpty() || tail.getFirst().id() != cached.lastId() || tail.size() > maxMessages) {
            return restore(conversationId, key);
        }

        List<ChatMessage> messages = cached.messages();
        if (tail.size() > 1) {
            List<ChatMessage> merged = new ArrayList<>(messages);
            tail.stream().skip(1).map(ArchiveMessage::message).forEach(merged::add);
            messages = List.copyOf(merged.subList(Math.max(0, merged.size() - maxMessages), merged.size()));
            writeWindow(key, new Window(tail.getLast().id(), messages));
        }
        return messages;
    }

    /** 清除 Redis 热窗口。需要时会重新从归档恢复。 */
    @Override
    public void clear(String conversationId) {
        try {
            redis.delete(cacheKey(conversationId));
        } catch (DataAccessException e) {
            log.debug("清除 Redis 对话窗口失败: type={}", e.getClass().getSimpleName());
        }
    }

    private List<ChatMessage> restore(String conversationId, String key) {
        List<ArchiveMessage> recent = archive.recent(conversationId, maxMessages);
        List<ChatMessage> messages = recent.stream().map(ArchiveMessage::message).toList();
        if (!recent.isEmpty()) {
            writeWindow(key, new Window(recent.getLast().id(), messages));
        }
        return messages;
    }

    private Window readWindow(String key) {
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null) {
                return null;
            }
            Window window = json.readValue(raw, Window.class);
            if (window != null && window.lastId() > 0 && window.messages() != null
                    && !window.messages().isEmpty() && window.messages().size() <= maxMessages
                    && window.messages().stream().noneMatch(Objects::isNull)) {
                return new Window(window.lastId(), List.copyOf(window.messages()));
            }
        } catch (JsonProcessingException e) {
            log.debug("Redis 对话窗口无法解析，准备从 PostgreSQL 重建");
        }
        return null;
    }

    private void writeWindow(String key, Window window) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(window), ttl);
        } catch (DataAccessException | JsonProcessingException e) {
            log.debug("缓存对话窗口失败: type={}", e.getClass().getSimpleName());
        }
    }

    private String cacheKey(String conversationId) {
        // 使用独立命名空间，避开旧版 Redis-only LIST。
        return "shana:chat-window:" + maxMessages + ":" + conversationId;
    }

    private record Window(long lastId, List<ChatMessage> messages) {
    }
}
