package com.shana.core.chat;

import com.shana.agent.Agent;
import com.shana.agent.AgentListener;
import com.shana.agent.AgentRequest;
import com.shana.agent.AgentResult;
import com.shana.agent.tool.ToolContext;
import com.shana.common.api.ErrorCode;
import com.shana.common.exception.BusinessException;
import com.shana.core.memory.ConversationSummarizer;
import com.shana.core.memory.MemoryPromptRenderer;
import com.shana.memory.ConversationMemory;
import com.shana.memory.LongTermMemory;
import com.shana.model.ChatMessage;
import com.shana.model.LlmProvider;
import com.shana.rag.KnowledgeBase;
import com.shana.rag.KnowledgePromptRenderer;
import com.shana.rag.store.RetrievedChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 问答链路编排：写上下文 → 拼长期记忆 → 拼检索资料 → 交给 Agent → 回写上下文 → 触发摘要。
 *
 * <p>本类刻意不出现任何厂商概念（HTTP、API key、JSON 字段），它只知道"有记忆、有知识库、有 Agent"，
 * 因此后续接入 Ollama 或自建微调模型时这里一行都不用改。
 *
 * <p>"模型怎么调、要不要调工具"交给 {@link Agent}，本类只负责"这一轮该让它看到什么"。
 * 两条职责分开后，工具循环从单轮加到多轮，这里一行没动。
 *
 * <p>长期记忆、摘要生成、知识库检索都是<b>可选依赖</b>：Redis 模式、内存模式、没配嵌入模型时
 * 它们不存在，链路照常工作，只是少了对应的能力。用 {@link ObjectProvider} 而不是必填构造参数，
 * 就是为了让"没有这项能力"是一种正常状态，而不是启动失败。
 */
@Service
public class ChatServiceImpl implements ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatServiceImpl.class);

    /**
     * 人设来源见 {@link PersonaResolver}：文件（热加载）→ 配置项 → 内置默认。
     * <p>放在 system 角色里而不是拼进用户消息，是为了让上下文更干净、也更省钱。
     */
    private final PersonaResolver personaResolver;

    /**
     * 拼进 prompt 的事实条数上限。
     * <p>库里可能积累了几百条，全塞进去既费钱又会稀释真正相关的信息；
     * 取最新的若干条，配合滚动摘要已经够用。真正的相关性排序留给后续的检索。
     */
    private static final int MAX_PROMPT_FACTS = 10;

    /**
     * 一次注入的检索资料条数上限。
     * <p>4 条 × 800 字≈ 3200 字符，是"够用且不至于压过对话本身"的量。
     * 塞 10 条看起来更保险，实际上会让模型在无关片段里反复纠结，反而答得更差。
     */
    private static final int MAX_KNOWLEDGE_CHUNKS = 4;

    private final ConversationMemory conversationMemory;
    private final Agent agent;
    private final ObjectProvider<LongTermMemory> longTermMemory;
    private final ObjectProvider<ConversationSummarizer> summarizer;
    private final ObjectProvider<KnowledgeBase> knowledgeBase;
    private final LlmProvider provider;
    private final boolean ragEnabled;

    public ChatServiceImpl(ConversationMemory conversationMemory,
                           Agent agent,
                           ObjectProvider<LongTermMemory> longTermMemory,
                           ObjectProvider<ConversationSummarizer> summarizer,
                           ObjectProvider<KnowledgeBase> knowledgeBase,
                           @Value("${shana.llm.provider:OPENAI_COMPATIBLE}") LlmProvider provider,
                           @Value("${shana.rag.enabled:true}") boolean ragEnabled,
                           PersonaResolver personaResolver) {
        this.conversationMemory = conversationMemory;
        this.agent = agent;
        this.longTermMemory = longTermMemory;
        this.summarizer = summarizer;
        this.knowledgeBase = knowledgeBase;
        this.provider = provider;
        this.ragEnabled = ragEnabled;
        this.personaResolver = personaResolver;
    }

    @Override
    public ChatReply reply(String conversationId, String senderId, String message) {
        AgentResult result = agent.run(new AgentRequest(provider, prepare(conversationId, senderId, message),
                new ToolContext(conversationId, senderId)));
        return finish(conversationId, result);
    }

    /**
     * 流式版本：除了"边生成边推"，与非流式完全同一条链路。
     *
     * <p>没有为流式单独写一份编排，是因为这份编排里每一步都有代价：漏掉一次记忆回写，
     * 用户下一轮就会觉得助手失忆；漏掉一次摘要触发，长期记忆就永远停在旧游标上。
     * 两条路径共享代码，才不会有"非流式好好的，一开流式就记不住"这种问题。
     */
    @Override
    public void replyStream(String conversationId, String senderId, String message, ChatStreamHandler handler) {
        AgentResult result = agent.run(
                new AgentRequest(provider, prepare(conversationId, senderId, message),
                        new ToolContext(conversationId, senderId)),
                bridge(handler));
        handler.onComplete(finish(conversationId, result));
    }

    /**
     * 写入用户消息并组装这一轮的完整 prompt。
     *
     * <p>先写消息再拼 prompt：即使本次调用失败，用户说过的话也留在上下文里，下一轮仍能接上；
     * 同时历史里已经包含刚写入的这条（时间正序），不需要再单独追加。
     */
    private List<ChatMessage> prepare(String conversationId, String senderId, String message) {
        // 旧 OneBot 群号和早期 REST 群会话都使用全局 ID，禁止复用其历史、摘要及事实。
        if (conversationId.startsWith("qq:group:") || conversationId.startsWith("group-")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "群聊会话已停用，请使用个人会话 ID");
        }
        // senderId 随消息落库，同时也传给工具上下文——工具可以据此判断"谁在问"
        conversationMemory.append(conversationId, ChatMessage.user(senderId, message));

        List<ChatMessage> history = conversationMemory.history(conversationId);
        List<ChatMessage> messages = new ArrayList<>(history.size() + 3);
        messages.add(ChatMessage.system(personaResolver.resolve()));
        appendLongTermMemory(conversationId, messages);
        appendKnowledge(message, messages);
        messages.addAll(history);
        return messages;
    }

    /**
     * 把 Agent 的结果写回会话并收尾。
     *
     * <p>只回写最终回复。工具调用的中间消息不落库：tool 消息必须紧跟它对应的 tool_calls 消息，
     * 而对话记忆按条读取、窗口还会截断，单独存下来只会在下次请求时被上游拒绝。
     */
    private ChatReply finish(String conversationId, AgentResult result) {
        if (!result.toolsUsed().isEmpty()) {
            log.info("本次回答调用了工具: conversationId={}, tools={}, rounds={}",
                    conversationId, result.toolsUsed(), result.rounds());
        }

        conversationMemory.append(conversationId, ChatMessage.assistant(result.content()));

        // 顺带触发一次后台摘要。是否真的需要摘要在方法内部判断，
        // 这里不阻塞、不抛异常——记忆更新失败不能影响用户拿到回复
        triggerSummarize(conversationId);

        return new ChatReply(conversationId, result.content(), result.usage(), result.toolsUsed());
    }

    /** 把 Agent 的回调转成用例层面的回调，两边接口分开演进，互不牵连。 */
    private static AgentListener bridge(ChatStreamHandler handler) {
        if (handler == ChatStreamHandler.NOOP) {
            return AgentListener.NOOP;
        }
        return new AgentListener() {
            @Override
            public void onRoundStart(int round) {
                handler.onRoundStart(round);
            }

            @Override
            public void onText(String delta) {
                handler.onDelta(delta);
            }

            @Override
            public void onToolCall(String toolName) {
                handler.onTool(toolName);
            }
        };
    }

    private void appendLongTermMemory(String conversationId, List<ChatMessage> messages) {
        LongTermMemory memory = longTermMemory.getIfAvailable();
        if (memory == null) {
            return;
        }

        String block = MemoryPromptRenderer.render(memory.load(conversationId, MAX_PROMPT_FACTS));
        if (!block.isBlank()) {
            // 用独立的 system 消息而不是拼进人设：摘要每次都会变，混在人设里
            // 会让"助手是谁"和"助手记得什么"两件事缠在一起，也不好按需整段丢弃
            messages.add(ChatMessage.system(block));
        }
    }

    /**
     * 检索知识库并注入参考资料。
     *
     * <p>三个刻意的克制：
     * <ul>
     *   <li>用当前这一句去检索，而不是整段对话——整段会把之前的话题一起带进来，越聊越偏；</li>
     *   <li>没有达标片段就完全不注入，不留一句"以下是参考资料：无"。空标题会诱导模型去猜；</li>
     *   <li>任何失败都只记日志。检索依赖外部嵌入服务，它挂了不该让用户连话都说不了。</li>
     * </ul>
     */
    private void appendKnowledge(String message, List<ChatMessage> messages) {
        if (!ragEnabled) {
            return;
        }
        KnowledgeBase knowledge = knowledgeBase.getIfAvailable();
        if (knowledge == null) {
            return;
        }

        try {
            List<RetrievedChunk> chunks = knowledge.search(message, MAX_KNOWLEDGE_CHUNKS);
            if (chunks.isEmpty()) {
                return;
            }
            messages.add(ChatMessage.system(KnowledgePromptRenderer.render(chunks)));
        } catch (RuntimeException e) {
            log.warn("知识库检索失败，本次不注入参考资料: cause={}", e.toString());
        }
    }

    private void triggerSummarize(String conversationId) {
        ConversationSummarizer conversationSummarizer = summarizer.getIfAvailable();
        if (conversationSummarizer == null) {
            return;
        }
        try {
            conversationSummarizer.summarizeAsync(conversationId);
        } catch (RuntimeException e) {
            // 异步任务提交失败（线程池队列满）不应该冒泡到调用方。
            // 摘要游标没有推进，下一次对话会重新触发，不会丢数据
            log.warn("提交后台摘要任务失败，本次跳过: conversationId={}, cause={}", conversationId, e.toString());
        }
    }
}
