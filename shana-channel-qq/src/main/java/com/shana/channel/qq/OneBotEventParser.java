package com.shana.channel.qq;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析 OneBot v11 私聊事件，支持消息段数组和 CQ 码文本。 */
public final class OneBotEventParser {

    /** CQ 码：{@code [CQ:at,qq=123]}，参数部分可省略。 */
    private static final Pattern CQ_CODE = Pattern.compile("\\[CQ:([a-zA-Z0-9_.-]+)((?:,[^\\]]*)?)]");

    public Optional<IncomingMessage> parse(JsonNode event) {
        if (event == null || !"message".equals(text(event, "post_type"))) {
            // message_sent 是我们自己发出去的消息，notice/request 是好友申请之类的事件，都不走问答
            return Optional.empty();
        }

        if (!"private".equals(text(event, "message_type"))) {
            return Optional.empty();
        }

        long selfId = event.path("self_id").asLong(0);
        if (selfId <= 0) {
            return Optional.empty();
        }

        long senderId = event.path("sender").path("user_id").asLong(event.path("user_id").asLong(0));
        if (senderId <= 0) {
            return Optional.empty();
        }

        String messageId = firstNonBlank(text(event, "message_id"), text(event, "message_seq"));
        Body body = event.path("message").isArray()
                ? parseArray(event.path("message"))
                : parseCqString(event.path("message").asText(text(event, "raw_message")));

        return Optional.of(new IncomingMessage(
                messageId,
                selfId,
                senderId,
                text(event, "sub_type"),
                body.text(),
                body.quotedMessageId()));
    }

    private Body parseArray(JsonNode segments) {
        StringBuilder text = new StringBuilder();
        Long quoted = null;

        for (JsonNode segment : segments) {
            String type = text(segment, "type");
            JsonNode data = segment.path("data");
            switch (type) {
                case "text" -> text.append(data.path("text").asText(""));
                case "reply" -> quoted = asLongOrNull(data.path("id").asText(null));
                default -> {
                    // 图片、表情、语音等：不参与问答正文，但也不该让整条消息失败
                }
            }
        }
        return new Body(text.toString().strip(), quoted);
    }

    private Body parseCqString(String raw) {
        if (raw == null || raw.isBlank()) {
            return new Body("", null);
        }
        StringBuilder text = new StringBuilder();
        Long quoted = null;
        Matcher matcher = CQ_CODE.matcher(raw);
        int cursor = 0;
        while (matcher.find()) {
            text.append(raw, cursor, matcher.start());
            cursor = matcher.end();
            String type = matcher.group(1);
            String params = matcher.group(2);
            if ("reply".equals(type)) {
                quoted = asLongOrNull(param(params, "id"));
            }
        }
        text.append(raw.substring(cursor));
        return new Body(unescape(text.toString()).strip(), quoted);
    }

    private static String param(String params, String key) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        for (String pair : params.substring(1).split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                return unescape(pair.substring(eq + 1));
            }
        }
        return null;
    }

    /** CQ 码里 {@code [ ] , &} 会被转义，还原后再送进模型，否则回复里会出现 &#91; 这种噪声。 */
    private static String unescape(String value) {
        return value.replace("&#91;", "[").replace("&#93;", "]")
                .replace("&#44;", ",").replace("&amp;", "&");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private static Long asLongOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private record Body(String text, Long quotedMessageId) {
    }
}
