package com.shana.api.openai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OpenAI 兼容接口配置。
 *
 * <p>主要面向 MiGPT / xiaogpt / Home Assistant 等支持自定义 OpenAI 接口的开源桥接端，
 * 让外部设备（例如小米小爱音箱）可以直接复用 Shana 的记忆、RAG 与工具能力。
 *
 * @param enabled               是否开启 {@code /v1/chat/completions} 与 {@code /v1/models}
 * @param apiKey                可选的 Bearer 鉴权密钥；留空时不校验 Authorization 头（适合内网调试）
 * @param defaultConversationId 请求未携带会话标识时使用的默认 {@code conversationId}
 * @param modelId               对外暴露与回显的模型 ID
 * @param ttsSanitize           是否对非流式回复做语音播报（TTS）清洗：去 Markdown、网址与表情
 * @param ttsMaxChars           TTS 清洗后的最大字数上限，{@code <= 0} 表示不截断
 */
@ConfigurationProperties(prefix = "shana.openai-compat")
public record OpenAiCompatProperties(
        Boolean enabled,
        String apiKey,
        String defaultConversationId,
        String modelId,
        Boolean ttsSanitize,
        Integer ttsMaxChars) {

    public boolean enabledOrDefault() {
        return enabled == null || enabled;
    }

    public String defaultConversationIdOrDefault() {
        return defaultConversationId == null || defaultConversationId.isBlank()
                ? "xiaoai:default"
                : defaultConversationId.strip();
    }

    public String modelIdOrDefault() {
        return modelId == null || modelId.isBlank() ? "shana" : modelId.strip();
    }

    public boolean ttsSanitizeOrDefault() {
        return ttsSanitize == null || ttsSanitize;
    }

    public int ttsMaxCharsOrDefault() {
        return ttsMaxChars == null ? 300 : ttsMaxChars;
    }
}
