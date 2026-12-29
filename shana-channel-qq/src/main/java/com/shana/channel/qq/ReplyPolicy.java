package com.shana.channel.qq;

/** 决定一条私聊消息是否可以进入问答。 */
public final class ReplyPolicy {

    /** 拒绝原因。命中任一条就忽略消息。 */
    public enum Rejection {
        /** 空正文（纯图片、纯表情），没有可问的内容 */
        EMPTY_TEXT,
        /** 自己发出去的消息，忽略，否则会自问自答 */
        SELF,
        USER_NOT_ALLOWED,
        PRIVATE_SUB_TYPE
    }

    /**
     * 判断结果。
     *
     * @param allowed   是否回复
     * @param rejection 拒绝原因，允许时为 {@code null}
     */
    public record Decision(boolean allowed, Rejection rejection) {

        static Decision allow() {
            return new Decision(true, null);
        }

        static Decision deny(Rejection rejection) {
            return new Decision(false, rejection);
        }
    }

    private final long ownerId;

    public ReplyPolicy(Long ownerId) {
        if (ownerId == null || ownerId <= 0) {
            throw new IllegalArgumentException("启用 QQ 渠道时，shana.qq.owner-id 必须是有效的 QQ 号");
        }
        this.ownerId = ownerId;
    }

    public Decision decide(IncomingMessage message) {
        if (message.text().isBlank()) {
            return Decision.deny(Rejection.EMPTY_TEXT);
        }
        if (message.senderId() == message.selfId()) {
            return Decision.deny(Rejection.SELF);
        }
        if (message.senderId() != ownerId) {
            return Decision.deny(Rejection.USER_NOT_ALLOWED);
        }
        if (!"friend".equals(message.subType())) {
            return Decision.deny(Rejection.PRIVATE_SUB_TYPE);
        }
        return Decision.allow();
    }
}
