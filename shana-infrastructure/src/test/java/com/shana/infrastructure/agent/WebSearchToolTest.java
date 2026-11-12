package com.shana.infrastructure.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebSearchToolTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private WebSearchTool tool(String provider) {
        return new WebSearchTool(provider, "test-key", 5, Duration.ofSeconds(5), "", mapper);
    }

    @Test
    @DisplayName("博查响应格式：data.webPages.value[] 被压成编号短行列表")
    void shouldFormatBochaResponse() throws Exception {
        String response = """
                {
                  "code": 200,
                  "data": {
                    "webPages": {
                      "value": [
                        {"name": "量子计算最新进展", "url": "https://example.com/a", "summary": "IBM 发布新芯片，纠错能力提升。"},
                        {"name": "第二篇", "url": "https://example.com/b", "summary": "概述……"}
                      ]
                    }
                  }
                }
                """;
        String formatted = tool("bocha").format("量子计算 最新进展", mapper.readTree(response));

        assertThat(formatted)
                .contains("1. 量子计算最新进展")
                .contains("来源：https://example.com/a")
                .contains("IBM 发布新芯片")
                .contains("2. 第二篇");
    }

    @Test
    @DisplayName("Tavily 响应格式：results[] 同样收敛为统一输出")
    void shouldFormatTavilyResponse() throws Exception {
        String response = """
                {
                  "results": [
                    {"title": "Tavily result", "url": "https://example.com/x", "content": "Some content about it."}
                  ]
                }
                """;
        String formatted = tool("tavily").format("anything", mapper.readTree(response));

        assertThat(formatted).contains("1. Tavily result").contains("https://example.com/x");
    }

    @Test
    @DisplayName("空结果明确告知模型，而不是返回空串让模型瞎猜")
    void shouldExplainEmptyResults() throws Exception {
        String formatted = tool("bocha").format("冷门词", mapper.readTree("{\"data\":{}}"));
        assertThat(formatted).contains("没有返回结果");
    }

    @Test
    @DisplayName("摘要超长会被截断，防止一次搜索撑爆上下文")
    void shouldTruncateLongSnippet() throws Exception {
        String longText = "长".repeat(1000);
        String response = """
                {"data": {"webPages": {"value": [{"name": "t", "url": "u", "summary": "%s"}]}}}
                """.formatted(longText);
        String formatted = tool("bocha").format("q", mapper.readTree(response));
        assertThat(formatted).hasSizeLessThan(500).contains("…");
    }

    @Test
    @DisplayName("缺 query 参数时抛异常，错误会回填给模型让它修正调用")
    void shouldRejectMissingQuery() {
        assertThatThrownBy(() -> tool("bocha").execute(new com.shana.agent.tool.ToolContext("c", "u"), "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("query");
    }

    @Test
    @DisplayName("count 越界被夹到配置上限")
    void shouldClampCount() throws Exception {
        WebSearchTool tool = new WebSearchTool("bocha", "k", 3, Duration.ofSeconds(5), "", mapper);
        assertThat(tool.config()).containsEntry("maxResults", 3);
    }

    @Test
    @DisplayName("未知供应商在启动/调用期就会暴露，不会静默变成没有工具")
    void shouldRejectUnknownProvider() {
        WebSearchTool tool = new WebSearchTool("baidu", "k", 5, Duration.ofSeconds(5), "", mapper);
        assertThatThrownBy(() -> tool.format("q", mapper.createObjectNode()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("baidu");
    }

    @Test
    @DisplayName("代理配置格式错误在构造期暴露，避免带着坏配置跑起来")
    void shouldRejectMalformedProxy() {
        assertThatThrownBy(() -> new WebSearchTool("tavily", "k", 5, Duration.ofSeconds(5),
                "127.0.0.1", mapper))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("proxy");
    }

    @Test
    @DisplayName("带 http:// 前缀的代理可正常解析，不留到请求时才报错")
    void shouldAcceptProxyWithScheme() {
        WebSearchTool tool = new WebSearchTool("tavily", "k", 5, Duration.ofSeconds(5),
                "http://127.0.0.1:3169", mapper);
        assertThat(tool.provider()).isEqualTo("tavily");
    }

    @Test
    @DisplayName("时效性参数按供应商各自的枚举名映射，不传就不加这个字段")
    void shouldMapFreshnessPerProvider() {
        assertThat(WebSearchTool.bochaFreshness("day")).isEqualTo("oneDay");
        assertThat(WebSearchTool.bochaFreshness("week")).isEqualTo("oneWeek");
        assertThat(WebSearchTool.bochaFreshness("")).isNull();

        assertThat(WebSearchTool.tavilyTimeRange("day")).isEqualTo("day");
        assertThat(WebSearchTool.tavilyTimeRange("y")).isEqualTo("year");
        assertThat(WebSearchTool.tavilyTimeRange("nonsense")).isNull();
    }

    @Test
    @DisplayName("搜索结果带上发布时间，模型才能判断拿到的是不是旧数据")
    void shouldIncludePublishedDate() {
        WebSearchTool tool = new WebSearchTool("tavily", "k", 5, Duration.ofSeconds(5), "", mapper);
        String json = """
                {"results":[{"title":"收盘快讯","url":"https://example.com/a",
                 "content":"上证指数收于 3649.18","published_date":"2026-11-12"}]}
                """;
        String out = tool.format("q", readTree(json));
        assertThat(out).contains("发布于 2026-11-12");
    }

    private com.fasterxml.jackson.databind.JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
