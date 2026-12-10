package com.shana.api.openai;

import com.shana.api.openai.OpenAiChatDtos.DeltaOutput;
import com.shana.api.openai.OpenAiChatDtos.StreamChoice;
import com.shana.api.openai.OpenAiChatDtos.StreamChunk;
import com.shana.api.stream.ClientGoneException;
import com.shana.core.chat.ChatReply;
import com.shana.core.chat.ChatStreamHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;

/**
 * 把 {@link ChatStreamHandler} 回调翻译为 OpenAI 标准的 {@code chat.completion.chunk} SSE 流。
 */
final class OpenAiSseStreamHandler implements ChatStreamHandler {

    private static final Logger log = LoggerFactory.getLogger(OpenAiSseStreamHandler.class);

    private final SseEmitter emitter;
    private final String completionId;
    private final long created;
    private final String model;
    private volatile boolean closed;
    private volatile boolean emittedTextInCurrentRound;

    OpenAiSseStreamHandler(SseEmitter emitter, String completionId, long created, String model) {
        this.emitter = emitter;
        this.completionId = completionId;
        this.created = created;
        this.model = model;
    }

    void start() {
        sendChunk(new DeltaOutput("assistant", null), null);
    }

    @Override
    public void onRoundStart(int round) {
        if (round > 1 && emittedTextInCurrentRound) {
            // OpenAI 流协议没有 reset 语义，多轮工具调用之间补一个换行分隔过渡语与最终回复
            sendChunk(new DeltaOutput(null, "\n"), null);
        }
        emittedTextInCurrentRound = false;
    }

    @Override
    public void onDelta(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        emittedTextInCurrentRound = true;
        sendChunk(new DeltaOutput(null, text), null);
    }

    @Override
    public void onComplete(ChatReply reply) {
        try {
            sendChunk(new DeltaOutput(null, null), "stop");
            sendDone();
        } finally {
            close();
        }
    }

    void fail(Throwable error) {
        if (closed) {
            return;
        }
        String message = error.getMessage() == null || error.getMessage().isBlank()
                ? "流式生成失败"
                : error.getMessage();
        try {
            emitter.send(SseEmitter.event()
                    .data(OpenAiChatDtos.ErrorResponse.of(message, "server_error", "stream_error"),
                            MediaType.APPLICATION_JSON));
            sendDone();
        } catch (IOException | IllegalStateException ex) {
            log.debug("发送 OpenAI 流错误时客户端已断开");
        } finally {
            close();
        }
    }

    void onTimeout() {
        closed = true;
        completeQuietly();
    }

    void onConnectionError(Throwable error) {
        closed = true;
        log.debug("OpenAI SSE 连接异常: {}", error.toString());
    }

    void markClosed() {
        closed = true;
    }

    void abortQuietly() {
        closed = true;
        completeQuietly();
    }

    private void close() {
        closed = true;
        completeQuietly();
    }

    private void completeQuietly() {
        try {
            emitter.complete();
        } catch (RuntimeException ex) {
            log.debug("结束 OpenAI SSE 连接时响应已不可用: {}", ex.toString());
        }
    }

    private void sendChunk(DeltaOutput delta, String finishReason) {
        if (closed) {
            throw new ClientGoneException(null);
        }
        StreamChunk chunk = new StreamChunk(
                completionId,
                "chat.completion.chunk",
                created,
                model,
                List.of(new StreamChoice(0, delta, finishReason)));
        try {
            emitter.send(SseEmitter.event().data(chunk, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            closed = true;
            throw new ClientGoneException(ex);
        }
    }

    private void sendDone() {
        if (closed) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().data("[DONE]"));
        } catch (IOException | IllegalStateException ex) {
            closed = true;
            throw new ClientGoneException(ex);
        }
    }
}
