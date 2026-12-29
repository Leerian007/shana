package com.shana.core.identity;

import java.util.Objects;

/** 由已认证的渠道入口创建。当前部署只有一个内部用户。 */
public record PersonalPrincipal(Channel channel, String externalId) {

    public static final long OWNER_ID = 1L;

    public enum Channel {
        WEB, OPENAI, QQ
    }

    public PersonalPrincipal {
        Objects.requireNonNull(channel, "channel");
        if (externalId == null || externalId.isBlank() || externalId.length() > 64) {
            throw new IllegalArgumentException("渠道身份无效");
        }
    }

    public long userId() {
        return OWNER_ID;
    }

    public static PersonalPrincipal web() {
        return new PersonalPrincipal(Channel.WEB, "web-owner");
    }

    public static PersonalPrincipal openAi() {
        return new PersonalPrincipal(Channel.OPENAI, "openai-owner");
    }

    public static PersonalPrincipal qq(long verifiedAccountId) {
        if (verifiedAccountId <= 0) {
            throw new IllegalArgumentException("QQ 身份无效");
        }
        return new PersonalPrincipal(Channel.QQ, Long.toString(verifiedAccountId));
    }
}
