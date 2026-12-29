package com.shana.infrastructure.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shana.memory.ArchiveMessage;
import com.shana.memory.ConversationArchive;
import com.shana.model.ChatMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ArchivedRedisConversationMemoryTest {

    private static final String SESSION = "personal-1";
    private static final String KEY = "shana:chat-window:2:personal-1";
    private static final Duration TTL = Duration.ofHours(24);

    private final ConversationArchive archive = mock(ConversationArchive.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final AtomicReference<String> value = new AtomicReference<>();

    private ValueOperations<String, String> values;
    private ArchivedRedisConversationMemory memory;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenAnswer(invocation -> value.get());
        doAnswer(invocation -> {
            value.set(invocation.getArgument(1));
            return null;
        }).when(values).set(eq(KEY), anyString(), eq(TTL));
        memory = new ArchivedRedisConversationMemory(archive, redis, new ObjectMapper(), 2, TTL);
    }

    @Test
    void appendWritesOnlyOnceToArchive() {
        ChatMessage message = ChatMessage.user("你好");
        memory.append(SESSION, message);

        verify(archive).append(SESSION, message);
        verifyNoInteractions(redis);
    }

    @Test
    void failedArchiveWriteCannotLeaveACacheOnlyMessage() {
        ChatMessage message = ChatMessage.user("你好");
        doThrow(new IllegalStateException("写入失败")).when(archive).append(SESSION, message);

        assertThatThrownBy(() -> memory.append(SESSION, message)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(redis);
    }

    @Test
    void lostWindowRestoresFromArchiveAndMergesNewMessages() {
        ArchiveMessage one = new ArchiveMessage(11, ChatMessage.user("你好"));
        ArchiveMessage two = new ArchiveMessage(20, ChatMessage.assistant("很高兴见到你"));
        ArchiveMessage three = new ArchiveMessage(21, ChatMessage.user("继续"));
        when(archive.recent(SESSION, 2)).thenReturn(List.of(one, two), List.of(two, three));
        when(archive.after(SESSION, 19, 3)).thenReturn(List.of(two, three));

        assertThat(memory.history(SESSION)).containsExactly(one.message(), two.message());
        assertThat(memory.history(SESSION)).containsExactly(two.message(), three.message());
        value.set(null);
        assertThat(memory.history(SESSION)).containsExactly(two.message(), three.message());

        verify(values, times(3)).set(eq(KEY), anyString(), eq(TTL));
        verify(archive, times(2)).recent(SESSION, 2);
    }

    @Test
    void staleCursorRebuildsWindowWithoutMixingOldMessages() {
        ArchiveMessage old = new ArchiveMessage(20, ChatMessage.user("旧会话"));
        ArchiveMessage fresh = new ArchiveMessage(30, ChatMessage.user("新消息"));
        when(archive.recent(SESSION, 2)).thenReturn(List.of(old), List.of(fresh));
        when(archive.after(SESSION, 19, 3)).thenReturn(List.of(fresh));

        assertThat(memory.history(SESSION)).containsExactly(old.message());
        assertThat(memory.history(SESSION)).containsExactly(fresh.message());
    }

    @Test
    void redisOutageReadsFromArchive() {
        ChatMessage message = ChatMessage.user("仍可使用 PostgreSQL");
        when(values.get(KEY)).thenThrow(new RedisConnectionFailureException("Redis 离线"));
        when(archive.recent(SESSION, 2)).thenReturn(List.of(new ArchiveMessage(20, message)));

        assertThat(memory.history(SESSION)).containsExactly(message);
    }
}
