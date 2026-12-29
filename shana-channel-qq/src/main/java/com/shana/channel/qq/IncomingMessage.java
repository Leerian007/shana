package com.shana.channel.qq;

import java.util.Objects;

/** OneBot 私聊消息。 */
public record IncomingMessage(
        String messageId,
        long selfId,
        long senderId,
        String subType,
        String text,
        Long quotedMessageId) {

    public IncomingMessage {
        Objects.requireNonNull(text, "text must not be null");
    }

    public String conversationId() {
        return "qq:private:" + senderId;
    }

    /** 聚合后保留首条消息的标识和引用信息。 */
    public IncomingMessage withText(String merged) {
        return new IncomingMessage(messageId, selfId, senderId, subType, merged, quotedMessageId);
    }
}
