package com.shana.infrastructure.persistence;

import com.shana.infrastructure.persistence.mapper.ConversationSummaryMapper;
import com.shana.infrastructure.persistence.mapper.MemoryFactMapper;
import com.shana.memory.FactKind;
import com.shana.memory.LongTermMemory;
import com.shana.memory.MemoryFact;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdbcLongTermMemoryTransactionTest {

    private static final List<MemoryFact> FACTS = List.of(MemoryFact.of(FactKind.FACT, "", "用户在学 Java"));

    @Test
    void shouldCommitFirstSummaryAndFacts() throws SQLException {
        Connection connection = mock(Connection.class);
        ConversationSummaryMapper summaries = mock(ConversationSummaryMapper.class);
        MemoryFactMapper facts = mock(MemoryFactMapper.class);
        when(summaries.upsertInitialSummary("personal", "摘要", 9L)).thenReturn(1);

        try (var context = context(connection, summaries, facts)) {
            LongTermMemory memory = context.getBean(LongTermMemory.class);
            assertThat(memory.commitSummary("personal", 0L, 9L, "摘要", FACTS)).isTrue();
        }

        verify(facts).insertIgnoreDuplicate("personal", "FACT", "", "用户在学 Java", 9L);
        verify(connection).commit();
        verify(connection, never()).rollback();
    }

    @Test
    void shouldRollBackWhenFactWriteFails() throws SQLException {
        Connection connection = mock(Connection.class);
        ConversationSummaryMapper summaries = mock(ConversationSummaryMapper.class);
        MemoryFactMapper facts = mock(MemoryFactMapper.class);
        when(summaries.advanceSummary("personal", "摘要", 9L, 4L)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return 1;
        });
        when(facts.insertIgnoreDuplicate("personal", "FACT", "", "用户在学 Java", 9L))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    throw new IllegalStateException("模拟数据库写入失败");
                });

        try (var context = context(connection, summaries, facts)) {
            LongTermMemory memory = context.getBean(LongTermMemory.class);
            assertThatThrownBy(() -> memory.commitSummary("personal", 4L, 9L, "摘要", FACTS))
                    .isInstanceOf(IllegalStateException.class);
        }

        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test
    void shouldSkipFactsWhenAnotherWriterAdvancedCursor() throws SQLException {
        Connection connection = mock(Connection.class);
        ConversationSummaryMapper summaries = mock(ConversationSummaryMapper.class);
        MemoryFactMapper facts = mock(MemoryFactMapper.class);

        try (var context = context(connection, summaries, facts)) {
            LongTermMemory memory = context.getBean(LongTermMemory.class);
            assertThat(memory.commitSummary("personal", 4L, 9L, "摘要", FACTS)).isFalse();
        }

        verify(summaries).advanceSummary("personal", "摘要", 9L, 4L);
        verifyNoInteractions(facts);
    }

    private AnnotationConfigApplicationContext context(Connection connection, ConversationSummaryMapper summaries,
                                                       MemoryFactMapper facts) throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        var context = new AnnotationConfigApplicationContext();
        context.register(TransactionConfiguration.class);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
        context.registerBean(JdbcLongTermMemory.class, () -> new JdbcLongTermMemory(summaries, facts));
        context.refresh();
        return context;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration {
    }
}
