package com.shana.core.conversation;

import com.shana.common.api.ErrorCode;
import com.shana.common.exception.BusinessException;
import com.shana.core.identity.PersonalPrincipal;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Service
public class ConversationService {

    private final ConversationRegistry registry;

    public ConversationService(ObjectProvider<ConversationRegistry> registryProvider) {
        this.registry = registryProvider.getIfAvailable(() -> ConversationService::localStorageId);
    }

    public ConversationSession open(PersonalPrincipal principal, String externalId) {
        Objects.requireNonNull(principal, "principal");
        if (externalId == null || externalId.isBlank() || externalId.length() > 64) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "会话 ID 长度必须为 1 至 64");
        }
        String alias = externalId.strip();
        String normalized = alias.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("qq:group:") || normalized.startsWith("group-")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "群聊会话已停用，请使用个人会话 ID");
        }
        if (principal.channel() == PersonalPrincipal.Channel.QQ) {
            if (!alias.equals("qq:private:" + principal.externalId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "该会话不属于当前 QQ 身份");
            }
        } else if (normalized.startsWith("qq:")) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "QQ 会话只能通过 QQ 渠道访问");
        }
        if (normalized.startsWith("session:") || normalized.startsWith("local-session:")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请使用外部会话 ID");
        }
        return new ConversationSession(principal, alias, registry.resolve(principal, alias));
    }

    private static String localStorageId(PersonalPrincipal principal, String externalId) {
        // 未启用 PostgreSQL 会话登记时，Redis 多实例仍需为同一会话计算同一个存储键。
        String key = principal.userId() + ":" + principal.channel() + ":" + principal.externalId() + ":" + externalId;
        return "local-session:" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
