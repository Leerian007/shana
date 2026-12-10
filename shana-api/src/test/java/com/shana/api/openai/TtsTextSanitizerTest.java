package com.shana.api.openai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TtsTextSanitizerTest {

    @Test
    @DisplayName("去除 Markdown 排版符号、链接、网址与表情，保留自然口语正文")
    void shouldStripMarkdownUrlsAndEmojis() {
        String raw = """
                ### 今日天气 🌤️
                - **北京**：晴，22度，详见 [气象局](https://weather.example.com/bj)
                - 参考链接：https://example.org/detail?a=1
                使用 `shana` 查询完成！😄
                """;

        String cleaned = TtsTextSanitizer.sanitize(raw, 300);

        assertThat(cleaned)
                .doesNotContain("###", "**", "https://", "[", "]", "`", "🌤", "😄")
                .contains("今日天气")
                .contains("北京：晴，22度，详见 气象局")
                .contains("使用 shana 查询完成！");
    }

    @Test
    @DisplayName("代码块被替换为简短提示，避免音箱逐字朗读代码")
    void shouldReplaceFencedCodeBlock() {
        String raw = "可以这样写：\n```java\nSystem.out.println(\"hi\");\n```";

        String cleaned = TtsTextSanitizer.sanitize(raw, 300);

        assertThat(cleaned)
                .doesNotContain("```", "System.out")
                .contains("可以这样写：")
                .contains("代码内容已省略");
    }

    @Test
    @DisplayName("超出最大字数时优先在句末标点处截断")
    void shouldTruncateAtSentenceBoundary() {
        String raw = "第一句话比较短。第二句话也不算长。第三句话会超出二十个字的限制，需要被截掉。";

        String cleaned = TtsTextSanitizer.sanitize(raw, 25);

        assertThat(cleaned).isEqualTo("第一句话比较短。第二句话也不算长。");
    }

    @Test
    @DisplayName("空白输入返回空字符串")
    void shouldReturnEmptyForBlankInput() {
        assertThat(TtsTextSanitizer.sanitize("   \n ", 300)).isEmpty();
        assertThat(TtsTextSanitizer.sanitize(null, 300)).isEmpty();
    }
}
