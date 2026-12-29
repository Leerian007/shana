package com.shana.core.conversation;

import com.shana.core.identity.PersonalPrincipal;

/** 按可信渠道身份和外部会话号查找或创建内部会话。 */
public interface ConversationRegistry {

    String resolve(PersonalPrincipal principal, String externalId);
}
