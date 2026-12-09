@validation @guardrails @phase1
Feature: Online Deterministic Guards & Core Banking (T24) Reconciliation
  As a Validation & Enrichment Agent
  I want to enforce deterministic math/schema invariants and reconcile extracted trades against Temenos T24
  So that zero arithmetic or schema hallucinations leak into Core Banking staging

  Rule: Online deterministic guards must catch math, date, checksum, and conditional schema violations before T24 calls

    @smoke @critical
    Scenario Outline: Reject payloads violating deterministic mathematical or schema invariants
      Given an extracted canonical trade payload with <violation_condition>
      When the online deterministic guards evaluate the payload
      Then the guard should fail with rule citation "<rule_id>"
      And the offending field should be flagged as Red / Discrepancy
      And Auto-Stage should be unconditionally blocked regardless of model confidence

      Examples:
        | violation_condition                                                 | rule_id          |
        | Notional * Price != Settlement Amount outside configured tolerance  | GUARD-MATH-001   |
        | settlement_date is earlier than trade_date                          | GUARD-DATE-001   |
        | isin fails ISO 6166 Luhn checksum validation                        | GUARD-ISIN-001   |
        | sum of tranche notionals does not equal total order notional        | GUARD-TRANCHE-01 |
        | STRUCTURED_NOTE has knock_in_barrier but missing observation_frequency | GUARD-COND-001   |
        | PRIVATE_PLACEMENT has called_amount greater than commitment_amount  | GUARD-PE-001     |

  Rule: Validated payloads must reconcile against RM blotter and pass T24 pre-settlement checks

    @critical
    Scenario: Reconcile extracted advice against RM pre-trade blotter and T24 master checks
      Given an extracted trade payload has passed all online deterministic guards
      And the RM blotter ticket "RM-TKT-2001" matches the trade instrument, direction, notional, price, and dates
      And Temenos T24 confirms sufficient cash/collateral, product suitability, and matching counterparty SSI
      When the validation agent runs T24 reconciliation and pre-settlement checks
      Then all reconciliation and pre-settlement checks should pass with rule citations
      And the trade should be eligible for Auto-Stage evaluation

    @critical
    Scenario Outline: Force Exception Queue routing on any pre-settlement or blotter hard-stop failure
      Given an extracted trade payload has high model confidence (>= 0.99) on all fields
      When Temenos T24 validation reports "<failure_type>"
      Then the validation should fail with rule citation "<rule_id>"
      And the trade must be routed to the Annotated Exception Queue regardless of confidence

      Examples:
        | failure_type                             | rule_id              |
        | Notional mismatch vs RM blotter ticket   | RECON-BLOTTER-001    |
        | Insufficient cash or collateral          | PRESETTLE-CASH-001   |
        | Client fails product suitability flag    | SUITABILITY-FLAG-04  |
        | Counterparty SSI does not match master   | SSI-MASTER-MATCH     |
        | EAM entity lacks active Power of Attorney | EAM-POA-CHECK-001    |
