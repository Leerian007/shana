package com.shana.core.chat;

import com.shana.core.conversation.ConversationSession;

/** 处理已通过渠道认证和会话归属检查的个人问答。 */
public interface ChatService {

    ChatReply reply(ConversationSession session, String message);

    /** 阻塞式生成并发出事件。HTTP 调用方在独立线程执行。 */
    void replyStream(ConversationSession session, String message, ChatStreamHandler handler);
}
