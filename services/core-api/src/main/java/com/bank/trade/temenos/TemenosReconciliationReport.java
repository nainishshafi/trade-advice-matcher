package com.bank.trade.temenos;

import java.util.List;

public record TemenosReconciliationReport(
        boolean allMatched,
        boolean degraded,
        String degradationReason,
        List<TemenosCheckResult> results
) {
    public static TemenosReconciliationReport degradedReport(String reason) {
        return new TemenosReconciliationReport(false, true, reason, List.of());
    }
}
