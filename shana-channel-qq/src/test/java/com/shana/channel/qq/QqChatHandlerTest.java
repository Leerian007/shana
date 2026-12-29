package com.shana.channel.qq;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shana.core.chat.ChatReply;
import com.shana.core.chat.ChatService;
import com.shana.core.chat.ChatStreamHandler;
import com.shana.core.conversation.ConversationRegistry;
import com.shana.core.conversation.ConversationService;
import com.shana.core.conversation.ConversationSession;
import com.shana.model.TokenUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 编排层测试：事件进、回复出。
 *
 * <p>用直连线程池（{@code Runnable::run}）而不是真池，测试就是确定性的；
 * 唯一的不确定来源是防抖窗口，所以窗口设为 150ms、等待给到 2s。
 *
 * <p>这里替身只实现端口（{@link ChatService}、{@link QqMessageSender}），
 * 不碰 WebSocket，也不碰模型——真正想守住的是"什么消息会走到模型"这条边界。
 */
class QqChatHandlerTest {

    private static final long SELF = 10000L;
    private static final long SENDER = 20001L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RecordingChatService chatService = new RecordingChatService();
    private final RecordingSender sender = new RecordingSender();
    private final Executor directExecutor = Runnable::run;

    @Test
    @DisplayName("指定账号的群消息和其他账号的好友私聊都不会进入问答")
    void shouldIgnoreGroupAndUnauthorizedFriendMessages() throws Exception {
        try (QqChatHandler handler = handler()) {
            handler.onEvent(objectMapper.readTree("""
                    {"post_type":"message","message_type":"group","sub_type":"normal",
                     "self_id":10000,"user_id":20001,"group_id":30001,"message_id":"m1",
                     "message":[{"type":"at","data":{"qq":"10000"}},
                                {"type":"text","data":{"text":"群里的问题"}}]}
                    """));
            handler.onEvent(privateEvent("m1", "另一个好友", "friend", 20002L));
            handler.onEvent(privateEvent("m1", "本人私聊", "friend"));

            assertThat(sender.await(2)).isTrue();
            assertThat(chatService.calls).hasSize(1);
            assertThat(chatService.calls.getFirst()).containsExactly("qq:private:20001", "20001", "本人私聊");
            assertThat(sender.messages).containsExactly("qq:private:20001|答：本人私聊");
        }
    }

    @Test
    @DisplayName("同一个人连发三条：合并成一次提问")
    void shouldMergeConsecutiveMessages() throws Exception {
        try (QqChatHandler handler = handler()) {

            handler.onEvent(privateEvent("m1", "那个", "friend"));
            Thread.sleep(20);
            handler.onEvent(privateEvent("m2", "刚才的链接", "friend"));
            Thread.sleep(20);
            handler.onEvent(privateEvent("m3", "能再发一下吗", "friend"));

            assertThat(sender.await(2)).isTrue();
            Thread.sleep(200);
            assertThat(chatService.calls).hasSize(1);
            assertThat(chatService.calls.get(0)[2]).isEqualTo("那个\n刚才的链接\n能再发一下吗");
        }
    }

    @Test
    @DisplayName("重复推送的消息 ID 只处理一次（断线重连后的常见现象）")
    void shouldIgnoreDuplicateMessageId() throws Exception {
        try (QqChatHandler handler = handler()) {

            handler.onEvent(privateEvent("dup", "在吗", "friend"));
            assertThat(sender.await(2)).isTrue();
            handler.onEvent(privateEvent("dup", "在吗", "friend"));
            Thread.sleep(250);

            assertThat(chatService.calls).hasSize(1);
        }
    }

    @Test
    @DisplayName("模型调用失败时给出兜底回复，而不是静默")
    void shouldReplyWithFailureHint() throws Exception {
        chatService.failure = new IllegalStateException("上游超时");
        try (QqChatHandler handler = handler()) {

            handler.onEvent(privateEvent("m1", "在吗", "friend"));

            assertThat(sender.await(2)).isTrue();
            assertThat(sender.messages).containsExactly("qq:private:20001|" + "抱歉，刚才没能答上来，稍后再问我一次。");
        }
    }

    @Test
    @DisplayName("好友私聊：不需要 @ 也能触发")
    void shouldAnswerFriendPrivateMessage() throws Exception {
        try (QqChatHandler handler = handler()) {

            handler.onEvent(privateEvent("p1", "在吗", "friend"));

            assertThat(sender.await(2)).isTrue();
            assertThat(chatService.calls.get(0)[0]).isEqualTo("qq:private:20001");
        }
    }

    @Test
    @DisplayName("群临时会话：默认不回复")
    void shouldIgnoreGroupTemporaryChat() throws Exception {
        try (QqChatHandler handler = handler()) {

            handler.onEvent(privateEvent("p1", "在吗", "group"));
            Thread.sleep(250);

            assertThat(chatService.calls).isEmpty();
        }
    }

    private QqChatHandler handler() {
        OneBotEventParser parser = new OneBotEventParser();
        ReplyPolicy policy = new ReplyPolicy(SENDER);
        var conversations = new ConversationService(new DefaultListableBeanFactory().getBeanProvider(ConversationRegistry.class));
        return new QqChatHandler(parser, policy, chatService, conversations, sender, directExecutor,
                Duration.ofMillis(150), 2000);
    }

    private JsonNode privateEvent(String messageId, String text, String subType) throws Exception {
        return privateEvent(messageId, text, subType, SENDER);
    }

    private JsonNode privateEvent(String messageId, String text, String subType, long senderId) throws Exception {
        String json = """
                {"post_type":"message","message_type":"private","sub_type":"%s",
                 "self_id":%d,"user_id":%d,"message_id":"%s","message":"%s"}
                """.formatted(subType, SELF, senderId, messageId, text);
        return objectMapper.readTree(json);
    }

    private static final class RecordingChatService implements ChatService {

        private final List<String[]> calls = new CopyOnWriteArrayList<>();
        private RuntimeException failure;

        @Override
        public ChatReply reply(ConversationSession session, String message) {
            if (failure != null) {
                throw failure;
            }
            calls.add(new String[]{session.externalId(), session.principal().externalId(), message});
            return new ChatReply(session.externalId(), "答：" + message, TokenUsage.unknown());
        }

        @Override
        public void replyStream(ConversationSession session, String message, ChatStreamHandler handler) {
            throw new UnsupportedOperationException("QQ 渠道不走流式");
        }
    }

    private static final class RecordingSender implements QqMessageSender {

        private final List<String> messages = new CopyOnWriteArrayList<>();
        private final CountDownLatch latch = new CountDownLatch(1);

        @Override
        public void reply(IncomingMessage to, String content) {
            messages.add(to.conversationId() + "|" + content);
            latch.countDown();
        }

        private boolean await(long seconds) throws InterruptedException {
            return latch.await(seconds, TimeUnit.SECONDS);
        }
    }
}
