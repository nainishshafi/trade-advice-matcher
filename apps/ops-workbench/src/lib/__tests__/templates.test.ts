import { describe, expect, it } from "vitest";
import { DEFAULT_TOLERANCE, normalizeTemplateProfile } from "@/lib/templates";

describe("normalizeTemplateProfile", () => {
  it("normalizes Core API camelCase TemplateProfileDto without missing tolerance_profile", () => {
    const dto = {
      id: "6df0100d-fb44-4031-a937-f97c8392399d",
      issuerTemplateId: "EAM_EQUITY_V1",
      version: 1,
      instrumentType: "EAM_EXECUTION",
      subProductType: "EQUITY_EXECUTION",
      status: "PUBLISHED",
      quarantineStatus: "QUARANTINED",
      burnInRemaining: 20,
      confidenceThresholds: { net_price: 0.95 },
      approvedBy: "ops-lead-2",
    };

    const normalized = normalizeTemplateProfile(dto);
    expect(normalized.issuer_template_id).toBe("EAM_EQUITY_V1");
    expect(normalized.instrument_type).toBe("EAM_EXECUTION");
    expect(normalized.quarantine_status).toBe("QUARANTINED");
    expect(normalized.burn_in_remaining).toBe(20);
    expect(normalized.tolerance_profile.default_confidence_threshold).toBe(
      DEFAULT_TOLERANCE.default_confidence_threshold,
    );
    expect(normalized.tolerance_profile.per_field_confidence_thresholds).toEqual({
      net_price: 0.95,
    });
    expect(normalized.mapping_rules).toEqual([]);
  });
});
