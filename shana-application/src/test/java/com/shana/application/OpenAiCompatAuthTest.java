package com.shana.application;

import com.shana.core.chat.ChatReply;
import com.shana.core.chat.ChatService;
import com.shana.core.conversation.ConversationService;
import com.shana.core.identity.PersonalPrincipal;
import com.shana.model.TokenUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "shana.openai-compat.api-key=shana-secret-key")
class OpenAiCompatAuthTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ConversationService conversations;

    @MockitoBean
    private ChatService chatService;

    @Test
    @DisplayName("配置了 api-key 时，缺少或错误的 Bearer token 返回 401")
    void shouldRejectInvalidBearerToken() throws Exception {
        mockMvc.perform(get("/v1/models"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("invalid_api_key"));

        mockMvc.perform(post("/v1/chat/completions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"model": "shana", "messages": [{"role": "user", "content": "你好"}]}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.type").value("authentication_error"));
    }

    @Test
    @DisplayName("携带正确 Bearer token 时正常响应")
    void shouldAcceptValidBearerToken() throws Exception {
        given(chatService.reply(conversations.open(PersonalPrincipal.openAi(), "xiaoai:default"), "你好"))
                .willReturn(new ChatReply("xiaoai:default", "在呢", TokenUsage.unknown()));

        mockMvc.perform(post("/v1/chat/completions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer shana-secret-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"model": "shana", "messages": [{"role": "user", "content": "你好"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.choices[0].message.content").value("在呢"));
    }
}
