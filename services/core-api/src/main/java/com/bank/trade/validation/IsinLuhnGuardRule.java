package com.bank.trade.validation;

import com.bank.trade.ingestion.InstrumentType;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * GUARD-ISIN-001: 12-char ISO 6166 format + Luhn checksum (mandatory for STRUCTURED_NOTE).
 */
@Component
public class IsinLuhnGuardRule implements GuardRule {

    public static final String RULE_ID = "GUARD-ISIN-001";
    private static final Pattern ISO_6166_PATTERN = Pattern.compile("^[A-Z]{2}[A-Z0-9]{9}[0-9]$");

    @Override
    public String ruleId() {
        return RULE_ID;
    }

    @Override
    public boolean supports(CanonicalTradePayload payload) {
        return payload.instrumentType() == InstrumentType.STRUCTURED_NOTE
                || (payload.isin() != null && !payload.isin().isBlank());
    }

    @Override
    public ValidationCheckOutcome evaluate(CanonicalTradePayload payload, ValidationContext context) {
        String isin = payload.isin();
        if (isin == null || isin.isBlank()) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "ISIN is mandatory for " + payload.instrumentType()));
        }

        String normalized = isin.trim().toUpperCase();
        if (!ISO_6166_PATTERN.matcher(normalized).matches()) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "ISIN does not match 12-char ISO 6166 format", "isin", normalized));
        }

        if (!isValidIsinLuhn(normalized)) {
            return ValidationCheckOutcome.failHard(RULE_ID, "DETERMINISTIC_GUARD",
                    Map.of("reason", "ISIN failed Luhn check digit verification", "isin", normalized));
        }

        return ValidationCheckOutcome.pass(RULE_ID, "DETERMINISTIC_GUARD");
    }

    /**
     * ISO 6166 Luhn checksum: convert letters A-Z to 10-35, concatenate digits,
     * then apply standard Luhn mod-10 from right to left.
     */
    public static boolean isValidIsinLuhn(String isin) {
        if (isin == null || !ISO_6166_PATTERN.matcher(isin).matches()) {
            return false;
        }
        StringBuilder digits = new StringBuilder(24);
        for (int i = 0; i < isin.length(); i++) {
            char ch = isin.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                digits.append(ch - 'A' + 10);
            } else {
                digits.append(ch);
            }
        }

        int sum = 0;
        boolean doubleDigit = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (doubleDigit) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            doubleDigit = !doubleDigit;
        }
        return sum % 10 == 0;
    }
}
