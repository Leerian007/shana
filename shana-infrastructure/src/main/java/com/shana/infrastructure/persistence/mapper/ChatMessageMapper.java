package com.shana.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shana.infrastructure.persistence.entity.ChatMessageEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * chat_message 表的 Mapper。
 *
 * <p>注册方式：由 {@code MybatisPlusConfig} 上的 {@code @MapperScan} 统一扫描，
 * 因此本接口不需要 {@code @Mapper} 注解。
 */
public interface ChatMessageMapper extends BaseMapper<ChatMessageEntity> {

    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{conversationId}, 0))")
    int lockConversation(@Param("conversationId") String conversationId);
}
