package com.shana.api.openai;

import com.shana.api.openai.OpenAiChatDtos.ChatCompletionRequest;
import com.shana.api.openai.OpenAiChatDtos.ChatCompletionResponse;
import com.shana.api.openai.OpenAiChatDtos.Choice;
import com.shana.api.openai.OpenAiChatDtos.ErrorResponse;
import com.shana.api.openai.OpenAiChatDtos.MessageInput;
import com.shana.api.openai.OpenAiChatDtos.MessageOutput;
import com.shana.api.openai.OpenAiChatDtos.ModelItem;
import com.shana.api.openai.OpenAiChatDtos.ModelListResponse;
import com.shana.api.openai.OpenAiChatDtos.Usage;
import com.shana.api.stream.ClientGoneException;
import com.shana.common.exception.BusinessException;
import com.shana.core.chat.ChatReply;
import com.shana.core.chat.ChatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

/**
 * OpenAI 兼容接口（{@code /v1/chat/completions}、{@code /v1/models}）。
 *
 * <p>设计目标：让支持自定义 OpenAI 接口的开源桥接端（如 MiGPT、xiaogpt、Home Assistant）
 * 无需改造代码即可把 Shana 当作底层大脑来用，自动复用记忆、RAG 与工具能力。
 *
 * <p>因为 Shana 服务端已维护完整会话历史，这里只从请求的 {@code messages} 中提取最新一条用户发言
 * 交给 {@link ChatService}，不会重复回灌客户端传来的历史消息。
 */
@RestController
@RequestMapping("/v1")
@ConditionalOnProperty(prefix = "shana.openai-compat", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OpenAiCompatController {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatController.class);
    private static final String SSE_MEDIA_TYPE = "text/event-stream;charset=UTF-8";
    private static final int MAX_ID_LENGTH = 64;

    private final ChatService chatService;
    private final ThreadPoolTaskExecutor chatStreamExecutor;
    private final OpenAiCompatProperties properties;
    private final long streamTimeoutMs;

    public OpenAiCompatController(ChatService chatService,
                                  @Qualifier("chatStreamExecutor") ThreadPoolTaskExecutor chatStreamExecutor,
                                  OpenAiCompatProperties properties,
                                  @Value("${shana.stream.timeout-ms:180000}") long streamTimeoutMs) {
        this.chatService = chatService;
        this.chatStreamExecutor = chatStreamExecutor;
        this.properties = properties;
        this.streamTimeoutMs = streamTimeoutMs;
    }

    @GetMapping("/models")
    public ResponseEntity<?> listModels(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        ResponseEntity<ErrorResponse> authError = checkAuth(authorization);
        if (authError != null) {
            return authError;
        }
        String modelId = properties.modelIdOrDefault();
        return ResponseEntity.ok(new ModelListResponse("list",
                List.of(new ModelItem(modelId, "model", "shana"))));
    }

    @PostMapping("/chat/completions")
    public Object chatCompletions(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = "X-Shana-Conversation-Id", required = false) String headerConversationId,
            @RequestHeader(value = "X-Shana-Sender-Id", required = false) String headerSenderId,
            @RequestHeader(value = "X-Shana-Tts-Sanitize", required = false) String headerTtsSanitize,
            @RequestBody(required = false) ChatCompletionRequest request) {
        ResponseEntity<ErrorResponse> authError = checkAuth(authorization);
        if (authError != null) {
            return authError;
        }
        if (request == null) {
            return ResponseEntity.badRequest().body(
                    ErrorResponse.of("请求体不能为空", "invalid_request_error", "empty_body"));
        }

        String userMessage = extractLatestUserMessage(request.messages());
        if (userMessage.isEmpty()) {
            return ResponseEntity.badRequest().body(
                    ErrorResponse.of("messages 中缺少有效的 user 消息", "invalid_request_error", "invalid_messages"));
        }

        String conversationId = resolveConversationId(headerConversationId, request.user());
        String senderId = resolveSenderId(headerSenderId, request.user());
        String modelId = request.model() != null && !request.model().isBlank()
                ? request.model().strip()
                : properties.modelIdOrDefault();
        String completionId = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        long created = Instant.now().getEpochSecond();

        if (Boolean.TRUE.equals(request.stream())) {
            return handleStream(conversationId, senderId, userMessage, completionId, created, modelId);
        }

        ChatReply reply = chatService.reply(conversationId, senderId, userMessage);
        String content = shouldSanitizeTts(headerTtsSanitize)
                ? TtsTextSanitizer.sanitize(reply.content(), properties.ttsMaxCharsOrDefault())
                : reply.content();

        int promptTokens = Math.max(0, reply.usage().promptTokens());
        int completionTokens = Math.max(0, reply.usage().completionTokens());
        Usage usage = new Usage(promptTokens, completionTokens, promptTokens + completionTokens);

        return ResponseEntity.ok()
                .header("X-Shana-Conversation-Id", conversationId)
                .body(new ChatCompletionResponse(
                        completionId,
                        "chat.completion",
                        created,
                        modelId,
                        List.of(new Choice(0, new MessageOutput("assistant", content), "stop")),
                        usage));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getErrorCode().code());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String type = status.is4xxClientError() ? "invalid_request_error" : "server_error";
        return ResponseEntity.status(status)
                .body(ErrorResponse.of(ex.getMessage(), type, String.valueOf(ex.getErrorCode().code())));
    }

    private ResponseEntity<SseEmitter> handleStream(String conversationId, String senderId, String userMessage,
                                                    String completionId, long created, String modelId) {
        SseEmitter emitter = new SseEmitter(streamTimeoutMs);
        OpenAiSseStreamHandler handler = new OpenAiSseStreamHandler(emitter, completionId, created, modelId);

        emitter.onTimeout(handler::onTimeout);
        emitter.onError(handler::onConnectionError);
        emitter.onCompletion(handler::markClosed);
        handler.start();

        try {
            chatStreamExecutor.execute(() -> produceStream(conversationId, senderId, userMessage, handler));
        } catch (RejectedExecutionException ex) {
            handler.markClosed();
            throw new BusinessException(com.shana.common.api.ErrorCode.SERVICE_UNAVAILABLE,
                    "当前并发过高，请稍后重试");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, SSE_MEDIA_TYPE)
                .header("X-Shana-Conversation-Id", conversationId)
                .body(emitter);
    }

    private void produceStream(String conversationId, String senderId, String userMessage,
                               OpenAiSseStreamHandler handler) {
        try {
            chatService.replyStream(conversationId, senderId, userMessage, handler);
        } catch (ClientGoneException ex) {
            log.debug("OpenAI 流式客户端已断开: conversationId={}", conversationId);
            handler.abortQuietly();
        } catch (RuntimeException ex) {
            if (ex instanceof BusinessException business) {
                log.warn("OpenAI 流式问答失败: conversationId={}, message={}",
                        conversationId, business.getMessage());
            } else {
                log.error("OpenAI 流式问答异常: conversationId={}", conversationId, ex);
            }
            handler.fail(ex);
        }
    }

    private ResponseEntity<ErrorResponse> checkAuth(String authorization) {
        String configuredKey = properties.apiKey();
        if (configuredKey == null || configuredKey.isBlank()) {
            return null;
        }
        String expected = configuredKey.strip();
        String provided = extractBearerToken(authorization);
        if (provided == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ErrorResponse.of("无效的 API Key", "authentication_error", "invalid_api_key"));
        }
        return null;
    }

    private static String extractBearerToken(String authorization) {
        if (authorization == null) {
            return null;
        }
        String trimmed = authorization.strip();
        if (trimmed.length() > 7 && trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).strip();
        }
        return null;
    }

    private static String extractLatestUserMessage(List<MessageInput> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageInput msg = messages.get(i);
            if (msg != null && "user".equalsIgnoreCase(msg.role())) {
                String text = msg.extractText();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    private String resolveConversationId(String headerConversationId, String requestUser) {
        String raw = firstNonBlank(headerConversationId, requestUser, properties.defaultConversationIdOrDefault());
        return boundLength(raw);
    }

    private static String resolveSenderId(String headerSenderId, String requestUser) {
        String raw = firstNonBlank(headerSenderId, requestUser, "xiaoai");
        return boundLength(raw);
    }

    private boolean shouldSanitizeTts(String headerTtsSanitize) {
        if (headerTtsSanitize != null && !headerTtsSanitize.isBlank()) {
            return Boolean.parseBoolean(headerTtsSanitize.strip());
        }
        return properties.ttsSanitizeOrDefault();
    }

    private static String firstNonBlank(String first, String second, String fallback) {
        if (first != null && !first.isBlank()) {
            return first.strip();
        }
        if (second != null && !second.isBlank()) {
            return second.strip();
        }
        return fallback;
    }

    /** 数据库 conversation_id / sender_id 上限为 64 字符，超长时保留前缀 + 短哈希避免截断冲突。 */
    private static String boundLength(String value) {
        if (value.length() <= MAX_ID_LENGTH) {
            return value;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            String suffix = HexFormat.of().formatHex(digest, 0, 8);
            return value.substring(0, MAX_ID_LENGTH - 1 - suffix.length()) + ":" + suffix;
        } catch (NoSuchAlgorithmException ex) {
            return value.substring(0, MAX_ID_LENGTH);
        }
    }
}
