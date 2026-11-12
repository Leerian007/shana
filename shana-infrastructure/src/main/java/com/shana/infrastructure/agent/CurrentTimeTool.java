package com.shana.infrastructure.agent;

import com.shana.agent.tool.Tool;
import com.shana.agent.tool.ToolContext;
import org.springframework.stereotype.Component;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 当前时间工具：回答"现在几点""今天星期几""今天是几号"这类问题。
 *
 * <p>模型没有时钟，这类问题它只能靠猜——而聊天里"现在几点"恰恰是最高频的问题之一。
 * 工具无参数，结果只有一行：时区固定东八区，格式对模型友好（ ISO 带星期）。
 * <p>这是第二个工具，也示范了最简形态：没有数据库、没有外呼，纯本地时间。
 * 想加自己的工具照这个抄——实现 {@link Tool}、标注 {@code @Component}，就进注册表了；
 * 模型能看到的工具永远只有代码里注册的这几个，它没法自己发明。
 */
@Component
public class CurrentTimeTool implements Tool {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss EEEE", java.util.Locale.CHINA);

    @Override
    public String name() {
        return "current_time";
    }

    @Override
    public String description() {
        return "获取当前日期、时间与星期（东八区）。回答“现在几点”“今天星期几”“今天是几号”“距离xx还有几天”这类问题时使用。"
                + "无参数。";
    }

    @Override
    public String execute(ToolContext context, String arguments) {
        ZonedDateTime now = ZonedDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
        return "当前时间：" + now.format(FORMATTER) + "（UTC+8）";
    }
}
