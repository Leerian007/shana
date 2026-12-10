package com.shana.api.openai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * OpenAI Chat Completions 兼容协议的请求与响应 DTO。
 *
 * <p>独立放在 {@code shana-api} 中，避免引入 {@code shana-model} 内部适配器结构，
 * 保持接口层契约稳定且只覆盖对外暴露所需的最小字段集。
 */
public final class OpenAiChatDtos {

    private OpenAiChatDtos() {
    }

    public record ChatCompletionRequest(
            String model,
            List<MessageInput> messages,
            Boolean stream,
            String user) {
    }

    public record MessageInput(
            String role,
            JsonNode content) {

        /** 兼容纯字符串和 OpenAI 多模态文本数组 {@code [{"type":"text","text":"..."}]}。 */
        public String extractText() {
            if (content == null || content.isNull()) {
                return "";
            }
            if (content.isTextual()) {
                return content.asText("").strip();
            }
            if (content.isArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonNode part : content) {
                    if (part.isTextual()) {
                        appendPart(sb, part.asText(""));
                    } else if ("text".equals(part.path("type").asText()) && part.has("text")) {
                        appendPart(sb, part.path("text").asText(""));
                    }
                }
                return sb.toString().strip();
            }
            return "";
        }

        private static void appendPart(StringBuilder sb, String part) {
            String trimmed = part == null ? "" : part.strip();
            if (trimmed.isEmpty()) {
                return;
            }
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(trimmed);
        }
    }

    public record ChatCompletionResponse(
            String id,
            String object,
            long created,
            String model,
            List<Choice> choices,
            Usage usage) {
    }

    public record Choice(
            int index,
            MessageOutput message,
            @JsonProperty("finish_reason") String finishReason) {
    }

    public record MessageOutput(
            String role,
            String content) {
    }

    public record Usage(
            @JsonProperty("prompt_tokens") int promptTokens,
            @JsonProperty("completion_tokens") int completionTokens,
            @JsonProperty("total_tokens") int totalTokens) {
    }

    public record StreamChunk(
            String id,
            String object,
            long created,
            String model,
            List<StreamChoice> choices) {
    }

    public record StreamChoice(
            int index,
            DeltaOutput delta,
            @JsonProperty("finish_reason") String finishReason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DeltaOutput(
            String role,
            String content) {
    }

    public record ModelListResponse(
            String object,
            List<ModelItem> data) {
    }

    public record ModelItem(
            String id,
            String object,
            @JsonProperty("owned_by") String ownedBy) {
    }

    public record ErrorResponse(ErrorDetail error) {

        public static ErrorResponse of(String message, String type, String code) {
            return new ErrorResponse(new ErrorDetail(message, type, code));
        }
    }

    public record ErrorDetail(
            String message,
            String type,
            String code) {
    }
}
