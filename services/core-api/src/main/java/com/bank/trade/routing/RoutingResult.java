package com.bank.trade.routing;

import java.util.List;

public record RoutingResult(
        RoutingDecision decision,
        List<String> reasons
) {
}
