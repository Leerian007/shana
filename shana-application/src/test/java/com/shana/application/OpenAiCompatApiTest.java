package com.shana.application;

import com.shana.common.api.ErrorCode;
import com.shana.common.exception.BusinessException;
import com.shana.core.chat.ChatReply;
import com.shana.core.chat.ChatService;
import com.shana.core.conversation.ConversationService;
import com.shana.core.identity.PersonalPrincipal;
import com.shana.core.chat.ChatStreamHandler;
import com.shana.model.TokenUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OpenAI 兼容接口（供 MiGPT / xiaogpt 等小爱音箱桥接端接入）的 HTTP 契约测试。
 */
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
class OpenAiCompatApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ConversationService conversations;

    @MockitoBean
    private ChatService chatService;

    @Test
    @DisplayName("GET /v1/models 返回可用模型列表")
    void shouldListModels() throws Exception {
        mockMvc.perform(get("/v1/models").header("Authorization", "Bearer owner-test-fixture"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.object").value("list"))
                .andExpect(jsonPath("$.data[0].id").value("shana"));
    }

    @Test
    @DisplayName("POST /v1/chat/completions 提取最后一条用户消息并返回 TTS 清洗后的 OpenAI 响应")
    void shouldReturnSanitizedOpenAiCompletion() throws Exception {
        given(chatService.reply(conversations.open(PersonalPrincipal.openAi(), "xiaoai:living-room"), "今天北京天气怎么样"))
                .willReturn(new ChatReply(
                        "xiaoai:living-room",
                        "**北京**今天晴天 ☀️，详情见 https://example.com/weather",
                        new TokenUsage(10, 12),
                        List.of("web_search")));

        mockMvc.perform(post("/v1/chat/completions").header("Authorization", "Bearer owner-test-fixture")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "model": "shana",
                                  "user": "xiaoai:living-room",
                                  "messages": [
                                    {"role": "system", "content": "ignored client system"},
                                    {"role": "user", "content": "上一句历史"},
                                    {"role": "assistant", "content": "上一句回答"},
                                    {"role": "user", "content": "今天北京天气怎么样"}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Shana-Conversation-Id", "xiaoai:living-room"))
                .andExpect(jsonPath("$.object").value("chat.completion"))
                .andExpect(jsonPath("$.model").value("shana"))
                .andExpect(jsonPath("$.choices[0].message.role").value("assistant"))
                .andExpect(jsonPath("$.choices[0].message.content").value("北京今天晴天 ，详情见"))
                .andExpect(jsonPath("$.choices[0].finish_reason").value("stop"))
                .andExpect(jsonPath("$.usage.prompt_tokens").value(10))
                .andExpect(jsonPath("$.usage.completion_tokens").value(12))
                .andExpect(jsonPath("$.usage.total_tokens").value(22));
    }

    @Test
    @DisplayName("支持通过 Header 显式指定会话 ID 并关闭 TTS 清洗，兼容多模态文本数组")
    void shouldSupportHeadersAndMultimodalContent() throws Exception {
        given(chatService.reply(conversations.open(PersonalPrincipal.openAi(), "study-speaker"), "帮我念这段Markdown"))
                .willReturn(new ChatReply("study-speaker", "**保留格式**", new TokenUsage(2, 3)));

        mockMvc.perform(post("/v1/chat/completions").header("Authorization", "Bearer owner-test-fixture")
                        .header("X-Shana-Conversation-Id", "study-speaker")
                        .header("X-Shana-Sender-Id", "u-1")
                        .header("X-Shana-Tts-Sanitize", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "model": "gpt-4o-mini",
                                  "messages": [
                                    {
                                      "role": "user",
                                      "content": [
                                        {"type": "text", "text": "帮我念这段Markdown"}
                                      ]
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("gpt-4o-mini"))
                .andExpect(jsonPath("$.choices[0].message.content").value("**保留格式**"));
    }

    @Test
    @DisplayName("stream=true 时返回 OpenAI chat.completion.chunk SSE 流并以 [DONE] 结束")
    void shouldStreamOpenAiChunks() throws Exception {
        willAnswer(invocation -> {
            ChatStreamHandler handler = invocation.getArgument(2);
            handler.onRoundStart(1);
            handler.onDelta("你好");
            handler.onDelta("呀");
            handler.onComplete(new ChatReply("xiaoai:default", "你好呀", new TokenUsage(3, 2)));
            return null;
        }).given(chatService).replyStream(eq(conversations.open(PersonalPrincipal.openAi(), "xiaoai:default")), eq("你好"), any());

        MvcResult result = mockMvc.perform(post("/v1/chat/completions").header("Authorization", "Bearer owner-test-fixture")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "model": "shana",
                                  "stream": true,
                                  "messages": [{"role": "user", "content": "你好"}]
                                }
                                """))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult dispatched = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn();

        String body = dispatched.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body)
                .contains("\"object\":\"chat.completion.chunk\"")
                .contains("\"role\":\"assistant\"")
                .contains("\"content\":\"你好\"")
                .contains("\"content\":\"呀\"")
                .contains("\"finish_reason\":\"stop\"")
                .contains("[DONE]");
    }

    @Test
    @DisplayName("缺少有效 user 消息时返回 OpenAI 风格 400 错误")
    void shouldRejectMissingUserMessage() throws Exception {
        mockMvc.perform(post("/v1/chat/completions").header("Authorization", "Bearer owner-test-fixture")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"model": "shana", "messages": [{"role": "system", "content": "hi"}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.type").value("invalid_request_error"))
                .andExpect(jsonPath("$.error.code").value("invalid_messages"));
    }

    @Test
    @DisplayName("上游业务异常翻译为 OpenAI 风格错误结构")
    void shouldTranslateBusinessExceptionToOpenAiError() throws Exception {
        given(chatService.reply(conversations.open(PersonalPrincipal.openAi(), "xiaoai:default"), "在吗"))
                .willThrow(new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "模型未配置"));

        mockMvc.perform(post("/v1/chat/completions").header("Authorization", "Bearer owner-test-fixture")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"model": "shana", "messages": [{"role": "user", "content": "在吗"}]}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.message").value("模型未配置"))
                .andExpect(jsonPath("$.error.type").value("server_error"))
                .andExpect(jsonPath("$.error.code").value("503"));
    }
}
