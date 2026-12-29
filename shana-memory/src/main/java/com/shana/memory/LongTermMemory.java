package com.shana.memory;

import java.util.List;

/**
 * 长期记忆端口：滚动摘要 + 关键信息。
 *
 * <p>与 {@link ConversationMemory} 的分工：
 * 后者是"原始对话的最近 N 条"，每条消息都在，用于逐字接上话；
 * 本接口是"压缩后的历史"，用于跨天、跨窗口地记住对话中发生过什么。
 * 两者不能互相替代——摘要会丢细节，原文会超出上下文窗口。
 *
 * <p>只定义读写两类操作，不涉及"什么时候该摘要"：那是编排层（core）的判断，
 * 换存储实现时不应该被迫重新想一遍触发策略。
 */
public interface LongTermMemory {

    /** 读取当前记忆快照；没有记忆时返回 {@link MemorySnapshot#empty()}，不返回 null。 */
    MemorySnapshot load(String conversationId, int maxFacts);

    /**
     * 在同一事务内推进摘要游标并写入事实。游标与预期值不一致时，两项写入都跳过。
     * 重复事实由存储实现按会话和内容去重。
     *
     * @return 是否成功提交本次摘要及事实
     */
    boolean commitSummary(String conversationId, long expectedCoveredMessageId, long coveredMessageId,
                          String summary, List<MemoryFact> facts);
}
