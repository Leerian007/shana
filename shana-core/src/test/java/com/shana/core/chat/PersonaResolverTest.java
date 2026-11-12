package com.shana.core.chat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PersonaResolverTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("三级来源：文件 > 配置 > 内置默认")
    void shouldFollowPriorityOrder() throws IOException {
        PersonaResolver fileFirst = new PersonaResolver("配置人设", createFile("文件人设").toString());
        assertThat(fileFirst.resolve()).isEqualTo("文件人设");

        PersonaResolver configFallback = new PersonaResolver("配置人设", missingFile());
        assertThat(configFallback.resolve()).isEqualTo("配置人设");

        PersonaResolver defaultFallback = PersonaResolver.fixed("");
        assertThat(defaultFallback.resolve()).isSameAs(PersonaResolver.DEFAULT_SYSTEM_PROMPT);
    }

    @Test
    @DisplayName("人设文件热加载：修改后下一次 resolve 立即拿到新内容，无需重建对象")
    void shouldReloadWhenFileChanges() throws IOException, InterruptedException {
        Path file = createFile("第一版人设");
        PersonaResolver resolver = new PersonaResolver("", file.toString());
        assertThat(resolver.resolve()).isEqualTo("第一版人设");

        // 同一毫秒内重写可能 mtime 不变，显式把修改时间往后拨一秒再断言
        Files.writeString(file, "第二版人设");
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(
                Files.getLastModifiedTime(file).toMillis() + 1000));

        assertThat(resolver.resolve()).isEqualTo("第二版人设");
    }

    @Test
    @DisplayName("空文件与不存在的文件同等对待，回落到下一级来源")
    void shouldTreatEmptyFileAsAbsent() throws IOException {
        Path file = createFile("   ");
        PersonaResolver resolver = new PersonaResolver("", file.toString());
        assertThat(resolver.resolve()).isSameAs(PersonaResolver.DEFAULT_SYSTEM_PROMPT);
    }

    @Test
    @DisplayName("人设文件指向不存在路径时安静回落，不抛异常")
    void shouldFallBackSilentlyWhenFileMissing() {
        PersonaResolver resolver = new PersonaResolver("", missingFile());
        assertThat(resolver.resolve()).isSameAs(PersonaResolver.DEFAULT_SYSTEM_PROMPT);
    }

    private Path createFile(String content) throws IOException {
        Path file = tempDir.resolve("persona-" + System.nanoTime() + ".md");
        Files.writeString(file, content);
        return file;
    }

    private String missingFile() {
        return tempDir.resolve("不存在-" + System.nanoTime() + ".md").toString();
    }
}
