@routing @hitl @4eyes @phase1 @phase2
Feature: Risk-Based Routing, Annotated Exception Queue & 4-Eyes Control
  As an Operations Maker and Checker
  I want clean trades Auto-Staged for 4-eyes release and exceptions triaged with visual PDF citations and pre-drafted queries
  So that manual review effort is reduced by 60-80% without compromising 4-eyes operational control

  Rule: Auto-Stage requires all confidence thresholds, deterministic guards, blotter match, and pre-settlement checks to pass

    @smoke @critical @phase2
    Scenario: Auto-Stage a clean trade while still requiring explicit 4-eyes Checker release
      Given all extracted canonical fields meet or exceed configured confidence thresholds
      And all online deterministic guards, blotter reconciliation, and T24 pre-settlement checks pass
      When the risk-based router evaluates the trade
      Then the trade should be routed to the Auto-Stage Queue
      And its status should require explicit release by a human Checker (checker_id != SYSTEM) before final booking

  Rule: Discrepancies or low-confidence fields route to the Annotated Exception Queue with visual triage and pre-drafted emails

    @critical
    Scenario: Render confidence-gated triage, side-by-side PDF highlights, and pre-drafted query email
      Given an extracted trade has:
        | field_name            | status | reason                              |
        | isin                  | Green  | High confidence and exact match     |
        | observation_frequency | Amber  | Confidence 0.82 below 0.90 threshold |
        | settlement_amount     | Red    | Mismatch against RM blotter         |
      When an Operations Maker opens the trade in the Annotated Exception Queue
      Then "isin" should be collapsed as verified
      And "observation_frequency" should be highlighted Amber for Maker confirmation
      And "settlement_amount" should be highlighted Red with a pre-drafted query email citing the discrepancy and source section
      And selecting any field should scroll the PDF viewer to the exact cited page and bounding box

    @critical @phase2
    Scenario: Capture structured Maker override diff without bypassing 4-eyes Checker release
      Given an Operations Maker "maker_alice" reviews an exception trade
      When "maker_alice" overrides "observation_frequency" from "DAILY" to "EUROPEAN" with reason code "LAYOUT_MISINTERPRETATION"
      Then the system should record original_extracted_value, corrected_value, document_hash, bounding_box, correction_reason_code, maker_id, and timestamp
      And the trade should move to the 4-Eyes Checker Release Queue

  Rule: Strict 4-Eyes separation must be enforced at all times

    @smoke @critical @security
    Scenario: Prevent the same user from acting as both Maker and Checker
      Given trade "TC-900" was staged or overridden by Operations Maker "ops_user_1"
      When "ops_user_1" attempts to release trade "TC-900" as Checker
      Then the system must reject the release action with a 4-eyes separation violation
      And only a different authorized Checker such as "ops_user_2" may release trade "TC-900"
