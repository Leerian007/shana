package com.shana.infrastructure.persistence;

import com.shana.memory.ArchiveMessage;
import com.shana.memory.ConversationArchive;
import com.shana.memory.ConversationMemory;
import com.shana.model.ChatMessage;

import java.util.List;

/** 直接从 PostgreSQL 归档读取最近的对话。 */
public class JdbcConversationMemory implements ConversationMemory {

    private final ConversationArchive archive;
    private final int maxMessages;

    public JdbcConversationMemory(ConversationArchive archive, int maxMessages) {
        if (maxMessages <= 0) {
            throw new IllegalArgumentException("shana.memory.max-messages 必须大于 0");
        }
        this.archive = archive;
        this.maxMessages = maxMessages;
    }

    @Override
    public void append(String conversationId, ChatMessage message) {
        archive.append(conversationId, message);
    }

    @Override
    public List<ChatMessage> history(String conversationId) {
        return archive.recent(conversationId, maxMessages).stream().map(ArchiveMessage::message).toList();
    }

    @Override
    public void clear(String conversationId) {
        archive.clear(conversationId);
    }
}
