package com.shana.channel.qq;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class OneBotMessageSenderTest {

    @Test
    void shouldSendAllChunksToThePrivateRecipient() {
        ObjectMapper mapper = new ObjectMapper();
        List<String> actions = new ArrayList<>();
        List<JsonNode> requests = new ArrayList<>();
        OneBotApi api = (action, params) -> {
            actions.add(action);
            requests.add((JsonNode) params);
            return CompletableFuture.completedFuture(mapper.createObjectNode());
        };
        OneBotMessageSender sender = new OneBotMessageSender(api, mapper, new ReplyChunker(4), Duration.ZERO);

        sender.reply(new IncomingMessage("1", 10000L, 20001L, "friend", "在吗", 123L), "一二三四五六七八");

        assertThat(actions).containsExactly("send_private_msg", "send_private_msg");
        assertThat(requests).allSatisfy(request -> {
            assertThat(request.path("user_id").asLong()).isEqualTo(20001L);
            assertThat(request.has("group_id")).isFalse();
        });
        assertThat(requests.get(0).at("/message/0/data/id").asText()).isEqualTo("123");
        assertThat(requests.get(0).at("/message/1/data/text").asText()).isEqualTo("一二三四");
        assertThat(requests.get(1).at("/message/0/data/text").asText()).isEqualTo("五六七八");
    }
}
