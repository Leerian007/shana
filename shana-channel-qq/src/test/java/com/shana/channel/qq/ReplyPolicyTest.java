package com.shana.channel.qq;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ReplyPolicyTest {

    private static final long SELF = 10000L;
    private static final long OWNER = 20001L;

    private final ReplyPolicy policy = new ReplyPolicy(OWNER);

    @Test
    void shouldRequireOwnerId() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ReplyPolicy(null))
                .withMessageContaining("shana.qq.owner-id");
        assertThatIllegalArgumentException().isThrownBy(() -> new ReplyPolicy(0L))
                .withMessageContaining("shana.qq.owner-id");
    }

    @Test
    void shouldAllowOwnerFriendMessage() {
        assertThat(policy.decide(message(OWNER, "friend", "在吗")).allowed()).isTrue();
    }

    @Test
    void shouldRejectAnotherFriend() {
        assertThat(policy.decide(message(20002L, "friend", "在吗")).rejection())
                .isEqualTo(ReplyPolicy.Rejection.USER_NOT_ALLOWED);
    }

    @Test
    void shouldRejectNonFriendMessagesFromOwner() {
        for (String type : new String[]{"group", "other", null}) {
            assertThat(policy.decide(message(OWNER, type, "在吗")).rejection())
                    .isEqualTo(ReplyPolicy.Rejection.PRIVATE_SUB_TYPE);
        }
    }

    @Test
    void shouldRejectSelfMessage() {
        assertThat(new ReplyPolicy(SELF).decide(message(SELF, "friend", "机器人回显")).rejection())
                .isEqualTo(ReplyPolicy.Rejection.SELF);
    }

    @Test
    void shouldRejectBlankText() {
        assertThat(policy.decide(message(OWNER, "friend", " ")).rejection())
                .isEqualTo(ReplyPolicy.Rejection.EMPTY_TEXT);
    }

    private IncomingMessage message(long senderId, String type, String text) {
        return new IncomingMessage("1", SELF, senderId, type, text, null);
    }
}
