package com.shana.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shana.infrastructure.persistence.entity.ConversationSummaryEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 摘要表访问。
 */
@Mapper
public interface ConversationSummaryMapper extends BaseMapper<ConversationSummaryEntity> {

    /** 首次写入。允许从旧记录的零游标推进。 */
    @Insert("""
            INSERT INTO conversation_summary (conversation_id, summary, covered_message_id, user_id)
            SELECT id, #{summary}, #{coveredMessageId}, user_id FROM conversation WHERE id = #{conversationId}
            ON CONFLICT (conversation_id) DO UPDATE
               SET summary = EXCLUDED.summary,
                   covered_message_id = EXCLUDED.covered_message_id,
                   updated_at = now()
             WHERE conversation_summary.covered_message_id = 0 AND conversation_summary.user_id = EXCLUDED.user_id
            """)
    int upsertInitialSummary(@Param("conversationId") String conversationId,
                             @Param("summary") String summary,
                             @Param("coveredMessageId") long coveredMessageId);

    /** 只有现有游标仍为读取时的值才推进。 */
    @Update("""
            UPDATE conversation_summary
               SET summary = #{summary},
                   covered_message_id = #{coveredMessageId},
                   updated_at = now()
             WHERE conversation_id = #{conversationId}
               AND user_id IS NOT NULL
               AND covered_message_id = #{expectedCoveredMessageId}
            """)
    int advanceSummary(@Param("conversationId") String conversationId,
                       @Param("summary") String summary,
                       @Param("coveredMessageId") long coveredMessageId,
                       @Param("expectedCoveredMessageId") long expectedCoveredMessageId);
}
