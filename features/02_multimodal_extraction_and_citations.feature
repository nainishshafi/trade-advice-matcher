@extraction @citations @phase1
Feature: Multimodal Extraction, Canonical Schema & Dual Citations
  As a Multimodal Extraction Agent
  I want to parse native/scanned PDFs and email bodies into the immutable Core Banking schema with strict document and rule citations
  So that every extracted value is verifiable, grounded, and ready for deterministic validation

  Rule: Extraction must conform to the immutable Core Banking target schema and product-specific rules

    @smoke @critical
    Scenario Outline: Extract product-specific fields into the canonical Core Banking schema
      Given a consolidated trade thread with a broker execution advice for "<instrument_type>"
      When the extraction agent parses the advice and email body
      Then the output should conform strictly to the Core Banking input contract
      And all required product-specific fields "<required_fields>" should be populated
      And each extracted field should include a calibrated confidence score between 0.00 and 1.00

      Examples:
        | instrument_type   | required_fields                                                                                                  |
        | STRUCTURED_NOTE   | issuer_name, underlying_basket, initial_fixing_date, maturity_date, strike_level, coupon_rate_or_formula         |
        | OTC_DERIVATIVE    | derivative_type, underlying_pair_or_rate, strike_rate, leverage_ratio, day_count_convention, isda_master_ref     |
        | PRIVATE_PLACEMENT | fund_or_spv_name, commitment_amount, called_amount, subscription_date, closing_date, accredited_investor_flag    |
        | EAM_EXECUTION     | eam_entity_id, executing_broker, execution_venue, gross_price, net_price, brokerage_commission, rm_order_ticket_ref |

  Rule: Every extracted field must carry verifiable, spatially tight document citations

    @critical
    Scenario: Attach document bounding-box citation and verify verbatim text consistency
      Given a broker term sheet PDF with hash "doc-hash-101" showing "Notional: USD 5,000,000" on page 1
      When the extraction agent emits canonical field "notional" as "5000000.00" with currency "USD"
      Then the field should attach a document citation with document_hash "doc-hash-101", page 1, tight bounding box, and verbatim_text_span "USD 5,000,000"
      And the online citation verification gate should confirm that "USD 5,000,000" deterministically normalizes to "5000000.00"

    @critical
    Scenario: Follow footnote cross-references and attach multi-span citations
      Given a structured note term sheet where the barrier cell on page 2 states "70% (See Footnote 2)"
      And Footnote 2 on page 2 specifies "European observation at maturity only"
      When the extraction agent extracts "knock_in_barrier" and "observation_frequency"
      Then "observation_frequency" should be normalized to "EUROPEAN"
      And the field citation should contain multi-span bounding boxes covering both the primary table cell and Footnote 2

    @guardrail @critical
    Scenario Outline: Downgrade and block Auto-Stage when citation verification fails
      Given an extracted field "<field_name>" has a citation issue "<citation_failure>"
      When the online citation verification gate evaluates the extracted payload
      Then the field should be downgraded to Red / Low Confidence
      And the field should be flagged with "BAD_CITATION"
      And Auto-Stage should be blocked for the trade

      Examples:
        | field_name    | citation_failure                                                   |
        | notional      | bounding box points to an empty region on page 3                   |
        | price_or_level | verbatim_text_span inside bounding box does not normalize to value |
        | strike_level  | primary cell references Footnote 1 but footnote span is missing    |
