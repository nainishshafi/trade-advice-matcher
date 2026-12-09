package com.bank.trade.validation;

/**
 * Stateless, deterministic neuro-symbolic guard rule executed in Zone A Java code.
 */
public interface GuardRule {

    String ruleId();

    boolean supports(CanonicalTradePayload payload);

    ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context);
}
