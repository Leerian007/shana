package com.shana.api.openai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 将模型输出的 Markdown / 富文本回复清洗为适合智能音箱 TTS 朗读的纯口语文本。
 *
 * <p>语音播报如果直接喂 Markdown，音箱会把星号、井号、网址和代码块语法逐字念出来。
 * 这里做纯字符串层面的克制清理：保留语义，去掉排版噪音，并在超出上限时尽量按句号边界截断。
 */
public final class TtsTextSanitizer {

    private static final Pattern FENCED_CODE_BLOCK = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern MARKDOWN_IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)]*\\)");
    private static final Pattern BARE_URL = Pattern.compile("https?://[^\\s)）\\]>\"']+");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]*)`");
    private static final Pattern HEADING_LINE = Pattern.compile("(?m)^\\s{0,3}#{1,6}\\s+");
    private static final Pattern BLOCKQUOTE_LINE = Pattern.compile("(?m)^\\s*>\\s?");
    private static final Pattern HORIZONTAL_RULE = Pattern.compile("(?m)^\\s*([-*_])\\1{2,}\\s*$");
    private static final Pattern UNORDERED_LIST = Pattern.compile("(?m)^\\s*[-*+]\\s+");
    private static final Pattern ORDERED_LIST = Pattern.compile("(?m)^\\s*\\d+[.)]\\s+");
    private static final Pattern EMPHASIS_MARKERS = Pattern.compile("(\\*\\*|__|~~)");
    private static final Pattern ITALIC_ASTERISK = Pattern.compile("(?<!\\w)\\*(?!\\s)|(?<!\\s)\\*(?!\\w)");
    private static final Pattern MULTI_SPACE = Pattern.compile("[ \\t\\x0B\\f\\r]+");
    private static final Pattern MULTI_COMMA = Pattern.compile("([，,])\\s*([，,])+|([。！？!?])\\s*[，,]+");

    private static final String CODE_OMITTED_HINT = "（代码内容已省略）";
    private static final String FALLBACK_REPLY = "内容已生成，请查看文字记录。";

    private TtsTextSanitizer() {
    }

    /**
     * 清洗文本并按需限制最大长度。
     *
     * @param raw      原始回复文本
     * @param maxChars 最大字符数；{@code <= 0} 表示不截断
     * @return 适合语音播报的纯文本
     */
    public static String sanitize(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }

        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        text = FENCED_CODE_BLOCK.matcher(text).replaceAll(CODE_OMITTED_HINT);
        text = MARKDOWN_IMAGE.matcher(text).replaceAll("");
        text = MARKDOWN_LINK.matcher(text).replaceAll("$1");
        text = BARE_URL.matcher(text).replaceAll("");
        text = INLINE_CODE.matcher(text).replaceAll("$1");
        text = HORIZONTAL_RULE.matcher(text).replaceAll("");
        text = HEADING_LINE.matcher(text).replaceAll("");
        text = BLOCKQUOTE_LINE.matcher(text).replaceAll("");
        text = UNORDERED_LIST.matcher(text).replaceAll("");
        text = ORDERED_LIST.matcher(text).replaceAll("");
        text = EMPHASIS_MARKERS.matcher(text).replaceAll("");
        text = ITALIC_ASTERISK.matcher(text).replaceAll("");
        text = stripEmojis(text);
        text = joinLinesForSpeech(text);
        text = MULTI_SPACE.matcher(text).replaceAll(" ").strip();
        text = cleanPunctuation(text);

        if (text.isEmpty()) {
            return FALLBACK_REPLY;
        }
        if (maxChars > 0 && text.length() > maxChars) {
            return truncateAtSentence(text, maxChars);
        }
        return text;
    }

    private static String stripEmojis(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isEmojiCodePoint(cp)) {
                continue;
            }
            sb.appendCodePoint(cp);
        }
        return sb.toString();
    }

    private static boolean isEmojiCodePoint(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF)
                || (cp >= 0x2600 && cp <= 0x27BF)
                || cp == 0xFE0F
                || cp == 0x200D;
    }

    private static String joinLinesForSpeech(String text) {
        String[] lines = text.split("\n+");
        StringBuilder sb = new StringBuilder(text.length());
        for (String rawLine : lines) {
            String line = rawLine.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                char prev = sb.charAt(sb.length() - 1);
                if (!isPausePunctuation(prev)) {
                    sb.append('，');
                } else {
                    sb.append(' ');
                }
            }
            sb.append(line);
        }
        return sb.toString();
    }

    private static String cleanPunctuation(String text) {
        Matcher matcher = MULTI_COMMA.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            if (matcher.group(3) != null) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(3)));
            } else {
                matcher.appendReplacement(sb, "，");
            }
        }
        matcher.appendTail(sb);
        return sb.toString().replaceAll("^[，,\\s]+", "").strip();
    }

    private static boolean isPausePunctuation(char c) {
        return c == '。' || c == '！' || c == '？' || c == '，' || c == '、'
                || c == '；' || c == '：' || c == '.' || c == '!' || c == '?'
                || c == ',' || c == ';' || c == ':' || c == '）' || c == ')';
    }

    private static String truncateAtSentence(String text, int maxChars) {
        int minAccept = Math.max(1, maxChars / 2);
        for (int i = Math.min(maxChars - 1, text.length() - 1); i >= minAccept; i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '.' || c == '!' || c == '?') {
                return text.substring(0, i + 1);
            }
        }
        if (maxChars <= 2) {
            return text.substring(0, maxChars);
        }
        return text.substring(0, maxChars - 1) + "…";
    }
}
