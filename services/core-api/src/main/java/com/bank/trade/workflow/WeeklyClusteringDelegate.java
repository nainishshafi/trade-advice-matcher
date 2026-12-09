package com.bank.trade.workflow;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.hitl.MistakeLedgerEntryRepository;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Handler for weekly Mistake Ledger clustering job.
 */
@Component("weeklyClusteringDelegate")
public class WeeklyClusteringDelegate implements WorkflowDelegateHandler {

    private static final UUID SYSTEM_BATCH_CASE_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private final MistakeLedgerEntryRepository mistakeRepository;
    private final HashChainAuditService auditService;

    public WeeklyClusteringDelegate(
            MistakeLedgerEntryRepository mistakeRepository,
            HashChainAuditService auditService) {
        this.mistakeRepository = mistakeRepository;
        this.auditService = auditService;
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> variables, String activityId) {
        long count = mistakeRepository.count();

        auditService.recordEvent(
                SYSTEM_BATCH_CASE_ID,
                "WEEKLY_CLUSTERING_TRIGGERED",
                "SYSTEM",
                Map.of("mistake_ledger_count", count));

        return Map.of("mistakeLedgerEntryCount", count);
    }
}
