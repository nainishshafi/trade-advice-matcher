package com.bank.trade.temenos;

import java.util.Map;

public record TemenosCheckResult(
        String checkCategory,
        String ruleId,
        boolean matched,
        Map<String, Object> detail
) {
}
