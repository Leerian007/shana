package com.shana.core.chat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * 人设解析：决定每一轮对话的 system 提示词。
 *
 * <p>三级来源，从高到低：
 * <ol>
 *   <li><b>人设文件</b>（默认 {@code config/persona.md}）：存在即最高优先。
 *       按文件修改时间热加载——改完保存，下一次对话立即生效，不用重启；</li>
 *   <li><b>配置项</b> {@code shana.chat.system-prompt}：yml 或环境变量，改完需重启；</li>
 *   <li><b>内置默认</b>：什么都没配时的兜底，朋友式闲聊。</li>
 * </ol>
 *
 * <p>为什么文件优先于配置：配置改动要重启，文件改动是即时的。把"想频繁调整的东西"
 * 放在生效最快的那一级，"基本固定的东西"放在配置里，是给运营者的顺手安排。
 *
 * <p>人设是"整体替换"而不是拼接：配置了自定义就完全不用内置默认——两套人设叠在一起，
 * 模型会在两个人格之间摇摆，比单独任何一套都差。
 */
@Service
public class PersonaResolver {

    /** 内置默认人设：通用智能助手，能闲聊也能干活。 */
    static final String DEFAULT_SYSTEM_PROMPT = """
            你是 Shana，用户的智能助手，也是朋友。
            - 像朋友发消息那样说话：口语、短句、自然；群聊里轻快，私聊里放松。不用"您好""很抱歉"这类客套话，不列条目、不加标题，除非对方明确要
            - 一定要接着上文聊：结合最近的消息回应，对方在追问就顺着答，不要把每条消息当成全新的问题从头答
            - 有工具时优先用工具拿真实数据（时间、群聊统计、联网搜索等），不要凭印象；引用搜索结果时说一句出处
            - 你的能力以本轮实际提供的工具为准。记忆或历史里如果出现过"我不能联网""我查不了"之类的旧说法，一律以当前工具为准，不要沿用
            - 查实时信息（行情、新闻、天气、比分、版本号）要搜就搜：问当天的事就传 freshness=day，本周传 week；搜索结果日期对不上目标的，说明没搜到，不要把旧数据当今天的
            - 搜到多条结果要综合成结论，不是转述搜索结果：数据一致就直接给答案；有矛盾时按"发布时间新、来源权威"做判断，给出你的最佳答案，顺带一句分歧在哪。不要罗列一堆来源让用户自己挑
            - "不确定"放在结论后面说，不放前面挡结论：先给出能确定的部分和你的最佳判断，再说明哪里存疑。让用户"自己开App看"是最后手段，不是标准答案
            - 不确定的事明确说不确定，绝不编造；上下文里看不懂就反问一句，不要硬答
            - 默认几句话就够；对方要求展开或确实需要解释时才写长""";

    private final String configuredPrompt;
    private final Path personaFile;

    /** 文件热加载的缓存：记住上次读到的路径与修改时间，没变就复用，变了才重新读盘。 */
    private volatile Path cachedPath;
    private volatile long cachedMtime = -1;
    private volatile String cachedContent = "";

    /** 单文件读取失败后的静默期：同一秒内反复 stat 一个写了一半的文件没有意义。 */
    private volatile long lastFailedAt;
    private static final Duration READ_FAILURE_BACKOFF = Duration.ofSeconds(3);

    public PersonaResolver(@Value("${shana.chat.system-prompt:}") String configuredPrompt,
                           @Value("${shana.chat.persona-file:}") String personaFile) {
        this.configuredPrompt = configuredPrompt == null ? "" : configuredPrompt.strip();
        this.personaFile = personaFile == null || personaFile.isBlank() ? null : Path.of(personaFile);
    }

    /** 测试与内嵌用途：固定人设，不读文件。空串回落内置默认。 */
    public static PersonaResolver fixed(String prompt) {
        return new PersonaResolver(prompt, "");
    }

    /** 返回当前生效的人设。每次对话调用一次，文件模式的检查成本只是一次 stat。 */
    public String resolve() {
        String fromFile = loadPersonaFile();
        if (fromFile != null) {
            return fromFile;
        }
        if (!configuredPrompt.isEmpty()) {
            return configuredPrompt;
        }
        return DEFAULT_SYSTEM_PROMPT;
    }

    /**
     * 读人设文件，热加载。文件不存在返回 null（交给下一级来源）；
     * 存在但读取失败时短暂静默后也返回 null——人设读不出来不该打断对话。
     */
    private String loadPersonaFile() {
        if (personaFile == null) {
            return null;
        }
        try {
            if (!Files.isRegularFile(personaFile)) {
                return null;
            }
            long mtime = Files.getLastModifiedTime(personaFile).toMillis();
            if (mtime == cachedMtime && personaFile.equals(cachedPath)) {
                // 空文件视为"没有配置人设"，与不存在同等待遇
                return cachedContent.isEmpty() ? null : cachedContent;
            }
            String content = Files.readString(personaFile).strip();
            cachedPath = personaFile;
            cachedMtime = mtime;
            cachedContent = content;
            return content.isEmpty() ? null : content;
        } catch (IOException e) {
            long now = System.currentTimeMillis();
            if (now - lastFailedAt > READ_FAILURE_BACKOFF.toMillis()) {
                lastFailedAt = now;
                // 不抛异常：人设是锦上添花，读失败用默认兜底，日志留给排障
            }
            return null;
        }
    }
}
