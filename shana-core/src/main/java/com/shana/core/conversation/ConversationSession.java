package com.shana.core.conversation;

import com.shana.core.identity.PersonalPrincipal;

/** 已解析归属的个人会话。外部会话号不直接用于查询历史。 */
public record ConversationSession(PersonalPrincipal principal, String externalId, String storageId) {
}
