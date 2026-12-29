package com.shana.infrastructure.persistence;

import com.shana.common.api.ErrorCode;
import com.shana.common.exception.BusinessException;
import com.shana.core.conversation.ConversationRegistry;
import com.shana.core.identity.PersonalPrincipal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Repository
@ConditionalOnExpression("${shana.archive.enabled:true} or ${shana.long-term-memory.enabled:true}")
public class JdbcConversationRegistry implements ConversationRegistry {

    private final JdbcClient jdbc;

    public JdbcConversationRegistry(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public String resolve(PersonalPrincipal principal, String externalId) {
        String channel = principal.channel().name();
        Long identityOwner = identityOwner(principal);
        if (identityOwner == null) {
            jdbc.sql("""
                    INSERT INTO user_identity (user_id, channel, external_id)
                    VALUES (:user, :channel, :identity)
                    ON CONFLICT (channel, external_id) DO NOTHING
                    """)
                    .param("user", principal.userId()).param("channel", channel)
                    .param("identity", principal.externalId()).update();
            identityOwner = identityOwner(principal);
        }
        if (identityOwner == null || identityOwner != principal.userId()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "渠道身份不属于当前用户");
        }

        OwnedConversation row = find(channel, externalId);
        if (row == null) {
            jdbc.sql("""
                    INSERT INTO conversation (id, user_id, channel, external_id)
                    VALUES (:id, :user, :channel, :external)
                    ON CONFLICT (channel, external_id) DO NOTHING
                    """)
                    .param("id", "session:" + UUID.randomUUID()).param("user", principal.userId())
                    .param("channel", channel).param("external", externalId).update();
            row = find(channel, externalId);
        }
        if (row == null || row.userId() != principal.userId()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "该会话不属于当前用户");
        }
        return row.id();
    }

    private Long identityOwner(PersonalPrincipal principal) {
        return jdbc.sql("""
                SELECT user_id FROM user_identity WHERE channel = :channel AND external_id = :identity
                """)
                .param("channel", principal.channel().name()).param("identity", principal.externalId())
                .query(Long.class).optional().orElse(null);
    }

    private OwnedConversation find(String channel, String externalId) {
        return jdbc.sql("""
                SELECT id, user_id FROM conversation WHERE channel = :channel AND external_id = :external
                """)
                .param("channel", channel).param("external", externalId)
                .query((row, number) -> new OwnedConversation(row.getString("id"), row.getLong("user_id")))
                .optional().orElse(null);
    }

    private record OwnedConversation(String id, long userId) {
    }
}
