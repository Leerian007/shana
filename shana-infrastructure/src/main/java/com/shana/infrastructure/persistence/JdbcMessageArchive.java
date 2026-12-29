package com.shana.infrastructure.persistence;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.shana.infrastructure.persistence.entity.ChatMessageEntity;
import com.shana.infrastructure.persistence.mapper.ChatMessageMapper;
import com.shana.memory.ArchiveMessage;
import com.shana.memory.ConversationArchive;
import com.shana.model.ChatMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 基于 PostgreSQL 的原始消息归档。
 */
@Component
@ConditionalOnProperty(prefix = "shana.archive", name = "enabled", havingValue = "true", matchIfMissing = true)
public class JdbcMessageArchive implements ConversationArchive {

    private final ChatMessageMapper chatMessageMapper;

    public JdbcMessageArchive(ChatMessageMapper chatMessageMapper) {
        this.chatMessageMapper = chatMessageMapper;
    }

    @Override
    @Transactional
    public void append(String conversationId, ChatMessage message) {
        Objects.requireNonNull(conversationId, "conversationId must not be null");
        Objects.requireNonNull(message, "message must not be null");
        // 同一会话按提交顺序分配消息 ID，防止摘要或缓存游标跳过稍晚提交的消息。
        chatMessageMapper.lockConversation(conversationId);
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setConversationId(conversationId);
        entity.setRole(MessageRoleCodec.toStorage(message.role()));
        entity.setSenderId(message.senderId());
        entity.setContent(message.content());
        entity.setCreatedAt(OffsetDateTime.now());
        chatMessageMapper.insert(entity);
    }

    @Override
    public List<ArchiveMessage> recent(String conversationId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<ChatMessageEntity> rows = chatMessageMapper.selectPage(new Page<>(1, limit, false),
                Wrappers.<ChatMessageEntity>lambdaQuery()
                        .eq(ChatMessageEntity::getConversationId, conversationId)
                        .orderByDesc(ChatMessageEntity::getId)).getRecords();
        return rows.reversed().stream().map(JdbcMessageArchive::toArchiveMessage).toList();
    }

    @Override
    @Transactional
    public void clear(String conversationId) {
        chatMessageMapper.lockConversation(conversationId);
        chatMessageMapper.delete(Wrappers.<ChatMessageEntity>lambdaQuery()
                .eq(ChatMessageEntity::getConversationId, conversationId));
    }

    @Override
    public List<ArchiveMessage> after(String conversationId, long afterMessageId, int limit) {
        if (limit <= 0) {
            return List.of();
        }

        // 严格大于游标 + 正序：保证"每次往前推进一点"，不会重复消费同一条消息
        Page<ChatMessageEntity> page = new Page<>(1, limit, false);
        List<ChatMessageEntity> rows = chatMessageMapper.selectPage(page,
                        Wrappers.<ChatMessageEntity>lambdaQuery()
                                .eq(ChatMessageEntity::getConversationId, conversationId)
                                .gt(ChatMessageEntity::getId, afterMessageId)
                                .orderByAsc(ChatMessageEntity::getId))
                .getRecords();

        return rows.stream().map(JdbcMessageArchive::toArchiveMessage).toList();
    }

    private static ArchiveMessage toArchiveMessage(ChatMessageEntity row) {
        return new ArchiveMessage(row.getId(),
                new ChatMessage(MessageRoleCodec.fromStorage(row.getRole()), row.getSenderId(), row.getContent()));
    }
}
