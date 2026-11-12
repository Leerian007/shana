package com.shana.infrastructure.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shana.agent.tool.Tool;
import com.shana.agent.tool.ToolContext;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 联网搜索工具：让模型能查到训练数据之外的最新信息。
 *
 * <p>LLM 本身永远没有网络访问能力——API 就是纯文本进出。ChatGPT"能上网"同样是
 * 后台先调搜索、把结果喂给模型。本类就是把这套机制搬进 Shana 的工具箱。
 *
 * <p>支持两个供应商（{@code shana.tools.web-search.provider}）：
 * <ul>
 *   <li><b>bocha</b>（博查）：国内可直连、中文效果好，付费；</li>
 *   <li><b>tavily</b>：面向 AI Agent 设计，每月免费额度；</li>
 * </ul>
 * 响应结构两家不同，解析分支在 {@link #search} 里收敛，格式化输出对模型统一。
 *
 * <p>安全边界与 {@code GroupMessageStatsTool} 一致：搜索词来自模型但结果是"网页摘要"，
 * 不会把任何网页原文直接注入上下文；条数被夹在 {@code maxResults} 上限内，
 * 防止一次调用把 prompt 撑爆。
 */
public class WebSearchTool implements Tool {

    private static final String NAME = "web_search";

    private final String provider;
    private final String apiKey;
    private final int maxResults;
    private final RestClient client;
    private final ObjectMapper objectMapper;

    public WebSearchTool(String provider, String apiKey, int maxResults,
                         Duration timeout, String proxy, ObjectMapper objectMapper) {
        this.provider = provider.toLowerCase();
        this.apiKey = apiKey;
        this.maxResults = Math.max(1, maxResults);
        this.objectMapper = objectMapper;
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) timeout.toMillis());
        factory.setReadTimeout((int) timeout.toMillis());
        applyProxy(factory, proxy);
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * 只给搜索请求挂代理，不改 JVM 全局代理。
     *
     * <p>全局 {@code -Dhttps.proxyHost} 会顺带把数据库驱动、Redis、LLM 调用都塞进代理，
     * 那些走本机或国内的服务本来不需要绕路，反而容易连不上。代理只作用于这一个工具，
     * 边界清楚，配置也能按供应商单独调（境外服务要代理，博查不要）。
     */
    private static void applyProxy(org.springframework.http.client.SimpleClientHttpRequestFactory factory,
                                   String proxy) {
        if (proxy == null || proxy.isBlank()) {
            return;
        }
        String trimmed = proxy.strip();
        String withoutScheme = trimmed.replaceFirst("^https?://", "");
        String[] parts = withoutScheme.split(":");
        if (parts.length != 2) {
            throw new IllegalArgumentException(
                    "shana.tools.web-search.proxy 格式应为 http://host:port，实际为: " + trimmed);
        }
        int port;
        try {
            port = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("代理端口不是数字: " + trimmed);
        }
        factory.setProxy(new java.net.Proxy(java.net.Proxy.Type.HTTP,
                new java.net.InetSocketAddress(parts[0], port)));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "联网搜索网页信息。回答时效性问题（最新新闻、现在的价格、某事物的最新版本、比分行情等）"
                + "或训练数据里可能没有的事实时使用。输入搜索词，返回带标题、链接、摘要和发布时间的搜索结果列表。"
                + "问当天的事情必须传 freshness=day（本周用 week），否则搜索引擎会返回几个月前的旧页面；"
                + "搜索结果里的发布时间若与目标日期不符，要如实说明没搜到，不要拿旧数据当今天的。";
    }

    @Override
    public String parametersSchema() {
        return """
                {
                  "type": "object",
                  "properties": {
                    "query": {
                      "type": "string",
                      "description": "搜索词，简洁的关键词组合效果最好"
                    },
                    "count": {
                      "type": "integer",
                      "description": "返回结果条数，默认 5",
                      "minimum": 1
                    },
                    "freshness": {
                      "type": "string",
                      "enum": ["day", "week", "month", "year"],
                      "description": "只要这段时间内发布的结果。问当天行情、今天的新闻时必须传 day，否则会搜到旧数据"
                    }
                  },
                  "required": ["query"]
                }
                """;
    }

    @Override
    public String execute(ToolContext context, String arguments) {
        JsonNode args = parseArguments(arguments);
        String query = args.path("query").asText("").strip();
        if (query.isEmpty()) {
            throw new IllegalArgumentException("web_search 缺少必填参数 query");
        }
        int count = clampCount(args.path("count").asInt(maxResults));
        String freshness = args.path("freshness").asText("").strip().toLowerCase();

        JsonNode payload = search(query, count, freshness);
        return format(query, payload);
    }

    /** 按供应商分发请求并返回原始响应 JSON。 */
    private JsonNode search(String query, int count, String freshness) {
        return switch (provider) {
            case "bocha" -> {
                var body = objectMapper.createObjectNode()
                        .put("query", query)
                        .put("summary", true)
                        .put("count", count);
                String mapped = bochaFreshness(freshness);
                if (mapped != null) {
                    body.put("freshness", mapped);
                }
                yield client.post()
                        .uri("https://api.bochaai.com/v1/web-search")
                        .header("Authorization", "Bearer " + apiKey)
                        .header("Content-Type", "application/json")
                        .body(body.toString())
                        .retrieve()
                        .body(JsonNode.class);
            }
            case "tavily" -> {
                var body = objectMapper.createObjectNode()
                        .put("query", query)
                        .put("max_results", count);
                String mapped = tavilyTimeRange(freshness);
                if (mapped != null) {
                    body.put("time_range", mapped);
                }
                yield client.post()
                        .uri("https://api.tavily.com/search")
                        .header("Authorization", "Bearer " + apiKey)
                        .header("Content-Type", "application/json")
                        .body(body.toString())
                        .retrieve()
                        .body(JsonNode.class);
            }
            default -> throw new IllegalStateException(
                    "未知的搜索供应商: " + provider + "（支持 bocha / tavily）");
        };
    }

    /** 博查的枚举值是 oneDay/oneWeek/oneMonth/oneYear，Tavily 是 day/week/month/year，两边各映射一次。 */
    static String bochaFreshness(String raw) {
        return switch (raw) {
            case "day", "d" -> "oneDay";
            case "week", "w" -> "oneWeek";
            case "month", "m" -> "oneMonth";
            case "year", "y" -> "oneYear";
            default -> null;
        };
    }

    static String tavilyTimeRange(String raw) {
        return switch (raw) {
            case "day", "d" -> "day";
            case "week", "w" -> "week";
            case "month", "m" -> "month";
            case "year", "y" -> "year";
            default -> null;
        };
    }

    /**
     * 把供应商原始响应压成给模型看的短行列表。
     * <p>博查响应是 {@code data.webPages.value[]}，Tavily 是 {@code results[]}；
     * 解析不到就明确返回"没有结果"，让模型知道这次搜索空手而归，而不是拿着 null 猜。
     */
    String format(String query, JsonNode payload) {
        JsonNode items = switch (provider) {
            case "bocha" -> payload.path("data").path("webPages").path("value");
            case "tavily" -> payload.path("results");
            default -> throw new IllegalStateException(
                    "未知的搜索供应商: " + provider + "（支持 bocha / tavily）");
        };
        if (!items.isArray() || items.isEmpty()) {
            return "搜索“" + query + "”没有返回结果。";
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (JsonNode item : items) {
            if (shown >= maxResults) {
                break;
            }
            String title = text(item, "name", "title");
            String url = text(item, "url", "url");
            String snippet = text(item, "summary", "content");
            // 发布日期必须一起给模型：没有它，模型无法判断搜到的是今天的行情还是一年前的缓存
            String published = text(item, "published_date", "datePublished");
            if (published.isEmpty()) {
                published = text(item, "dateLastCrawled", "dateLastCrawled");
            }
            if (snippet.length() > 300) {
                snippet = snippet.substring(0, 300) + "…";
            }
            sb.append(++shown).append(". ").append(title).append('\n');
            if (!url.isEmpty()) {
                sb.append("   来源：").append(url);
                if (!published.isEmpty()) {
                    sb.append("（发布于 ").append(published).append('）');
                }
                sb.append('\n');
            } else if (!published.isEmpty()) {
                sb.append("   发布于 ").append(published).append('\n');
            }
            if (!snippet.isEmpty()) {
                sb.append("   ").append(snippet.replace('\n', ' ')).append('\n');
            }
        }
        return sb.toString().strip();
    }

    private JsonNode parseArguments(String arguments) {
        try {
            return arguments == null || arguments.isBlank()
                    ? objectMapper.createObjectNode()
                    : objectMapper.readTree(arguments);
        } catch (Exception e) {
            throw new IllegalArgumentException("web_search 参数不是合法 JSON: " + e.getMessage());
        }
    }

    private int clampCount(int requested) {
        return Math.min(Math.max(1, requested), maxResults);
    }

    private static String text(JsonNode item, String bochaField, String tavilyField) {
        JsonNode node = item.path(bochaField);
        if (node.isMissingNode()) {
            node = item.path(tavilyField);
        }
        return node.asText("");
    }

    /** 仅供测试暴露供应商名。 */
    String provider() {
        return provider;
    }

    /** 仅供测试暴露配置的条数上限。 */
    Map<String, Object> config() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("provider", provider);
        cfg.put("maxResults", maxResults);
        return cfg;
    }
}
