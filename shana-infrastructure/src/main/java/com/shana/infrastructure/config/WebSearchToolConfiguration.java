package com.shana.infrastructure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shana.agent.tool.Tool;
import com.shana.infrastructure.agent.WebSearchTool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 联网搜索工具的装配。
 *
 * <p>用 {@code shana.tools.web-search.enabled} 显式开关而不是"配了 key 就生效"：
 * {@code @ConditionalOnProperty} 无法区分"key 为空串"和"没配 key"，而把一个缺 key
 * 的搜索工具注册进表里，模型一调用就撞 401，工具列表里还留着它勾人。显式开关 +
 * 启动时校验 key，错误在启动阶段就暴露，而不是用户聊到一半才发现。
 */
@Configuration(proxyBeanMethods = false)
public class WebSearchToolConfiguration {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(WebSearchToolConfiguration.class);

    @Bean
    @ConditionalOnProperty(prefix = "shana.tools.web-search", name = "enabled", havingValue = "true")
    Tool webSearchTool(ObjectMapper objectMapper,
                       @Value("${shana.tools.web-search.provider:bocha}") String provider,
                       @Value("${shana.tools.web-search.api-key:}") String apiKey,
                       @Value("${shana.tools.web-search.max-results:5}") int maxResults,
                       @Value("${shana.tools.web-search.timeout:10s}") Duration timeout,
                       @Value("${shana.tools.web-search.proxy:}") String proxy) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "shana.tools.web-search.enabled=true 但未配置 api-key；请在 application-secret.yml 或环境变量 SHANA_TOOLS_WEB_SEARCH_API_KEY 中提供");
        }
        // 启动日志里报一次，省得靠"问一句试试"来确认工具到底有没有注册上
        log.info("联网搜索工具已启用: provider={}, maxResults={}, proxy={}",
                provider, maxResults, proxy == null || proxy.isBlank() ? "直连" : proxy);
        return new WebSearchTool(provider, apiKey, maxResults, timeout, proxy, objectMapper);
    }
}
