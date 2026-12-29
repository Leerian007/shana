package com.shana.infrastructure.persistence;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.shana.core.identity.PersonalPrincipal;
import com.shana.infrastructure.persistence.entity.ConversationSummaryEntity;
import com.shana.infrastructure.persistence.entity.MemoryFactEntity;
import com.shana.infrastructure.persistence.mapper.ConversationSummaryMapper;
import com.shana.infrastructure.persistence.mapper.MemoryFactMapper;
import com.shana.memory.FactKind;
import com.shana.memory.LongTermMemory;
import com.shana.memory.MemoryFact;
import com.shana.memory.MemorySnapshot;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于 PostgreSQL 的摘要与事实存储。
 */
@Component
@ConditionalOnProperty(prefix = "shana.long-term-memory", name = "enabled", havingValue = "true", matchIfMissing = true)
public class JdbcLongTermMemory implements LongTermMemory {

    private final ConversationSummaryMapper summaryMapper;
    private final MemoryFactMapper factMapper;

    public JdbcLongTermMemory(ConversationSummaryMapper summaryMapper, MemoryFactMapper factMapper) {
        this.summaryMapper = summaryMapper;
        this.factMapper = factMapper;
    }

    @Override
    public MemorySnapshot load(String conversationId, int maxFacts) {
        ConversationSummaryEntity summary = summaryMapper.selectOne(
                Wrappers.<ConversationSummaryEntity>lambdaQuery()
                        .eq(ConversationSummaryEntity::getConversationId, conversationId)
                        .eq(ConversationSummaryEntity::getUserId, PersonalPrincipal.OWNER_ID));
        // maxFacts <= 0 表示"只要摘要和游标"，摘要流程用得到，没必要多查一次事实表
        List<MemoryFact> facts = maxFacts > 0 ? loadFacts(conversationId, maxFacts) : List.of();

        return new MemorySnapshot(
                summary == null ? null : summary.getSummary(),
                // 字段在库里是 NOT NULL，这里仍按可空处理：手写 SQL 或迁移异常时不要炸在拆箱上
                summary == null || summary.getCoveredMessageId() == null ? 0L : summary.getCoveredMessageId(),
                facts);
    }

    @Override
    @Transactional
    public boolean commitSummary(String conversationId, long expectedCoveredMessageId, long coveredMessageId,
                                 String summary, List<MemoryFact> facts) {
        if (coveredMessageId <= expectedCoveredMessageId) {
            throw new IllegalArgumentException("摘要游标必须向前推进");
        }
        int updated = expectedCoveredMessageId == 0
                ? summaryMapper.upsertInitialSummary(conversationId, summary, coveredMessageId)
                : summaryMapper.advanceSummary(conversationId, summary, coveredMessageId, expectedCoveredMessageId);
        if (updated == 0) {
            return false;
        }

        for (MemoryFact fact : facts) {
            // 重复条目由唯一约束挡掉，这里不做"先查再插"，省一次往返也避免并发写重
            factMapper.insertIgnoreDuplicate(
                    conversationId,
                    fact.kind().name(),
                    fact.subject(),
                    fact.content(),
                    coveredMessageId);
        }
        return true;
    }

    private List<MemoryFact> loadFacts(String conversationId, int maxFacts) {
        // 与上下文实现一样关掉 count：这里只关心"最新几条"，总数没有意义
        Page<MemoryFactEntity> page = new Page<>(1, maxFacts, false);
        List<MemoryFactEntity> rows = factMapper.selectPage(page,
                        Wrappers.<MemoryFactEntity>lambdaQuery()
                                .eq(MemoryFactEntity::getConversationId, conversationId)
                                .eq(MemoryFactEntity::getUserId, PersonalPrincipal.OWNER_ID)
                                .orderByDesc(MemoryFactEntity::getId))
                .getRecords();

        List<MemoryFact> facts = new ArrayList<>(rows.size());
        for (MemoryFactEntity row : rows) {
            facts.add(MemoryFact.of(parseKind(row.getKind()), row.getSubject(), row.getContent()));
        }
        return List.copyOf(facts);
    }

    private FactKind parseKind(String kind) {
        try {
            return FactKind.valueOf(kind);
        } catch (IllegalArgumentException | NullPointerException e) {
            // 类别是抽取时自己写的枚举名，出现未知值说明数据被外部改过。
            // 降级成 FACT 而不是直接失败：一条类别不明的事实仍然有信息价值，
            // 不值得让整段记忆读取失败。
            return FactKind.FACT;
        }
    }
}
