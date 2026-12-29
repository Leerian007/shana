package com.shana.memory;

import com.shana.model.ChatMessage;

import java.util.List;

/** 持久化原始对话，提供短期窗口和增量摘要所需的历史查询。 */
public interface ConversationArchive {

    void append(String conversationId, ChatMessage message);

    /** 读取最近一批消息，按消息 ID 正序返回。 */
    List<ArchiveMessage> recent(String conversationId, int limit);

    /** 清除指定会话的原始消息。 */
    void clear(String conversationId);

    /**
     * 读取 ID 严格大于 {@code afterMessageId} 的最早一批消息，按 ID 正序。
     *
     * @param limit 单批上限，避免一次把几万条消息读进内存
     */
    List<ArchiveMessage> after(String conversationId, long afterMessageId, int limit);
}
