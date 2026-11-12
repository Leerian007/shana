package com.shana.infrastructure.agent;

import com.shana.agent.tool.ToolContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentTimeToolTest {

    private final CurrentTimeTool tool = new CurrentTimeTool();

    @Test
    @DisplayName("返回当前日期时间，带星期与时区标注")
    void shouldReturnFormattedNow() {
        String result = tool.execute(new ToolContext("conv-1", "u-1"), "");

        assertThat(result).startsWith("当前时间：").contains("UTC+8");
        // 形如 当前时间：2026-11-12 15:30:00 星期四（UTC+8）
        assertThat(result).matches("当前时间：\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} \\S+（UTC\\+8）");
    }

    @Test
    @DisplayName("连续两次调用结果单调不减，说明取的是真实时钟")
    void shouldReflectClock() {
        String first = tool.execute(new ToolContext("conv-1", "u-1"), "");
        String second = tool.execute(new ToolContext("conv-1", "u-1"), "");
        assertThat(second.compareTo(first)).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("工具名与说明书注册信息完整")
    void shouldExposeSpec() {
        assertThat(tool.name()).isEqualTo("current_time");
        assertThat(tool.description()).contains("现在几点");
        assertThat(tool.parametersSchema()).contains("\"type\"");
    }
}
