@privacy @security @audit @phase1
Feature: Pre-LLM PII Masking, Fail-Closed Egress & Immutable Audit Trail
  As a Compliance Officer and Security Architect
  I want all client PII masked and visually redacted locally before LLM inference and every action logged immutably for 7 years
  So that zero unmasked PII ever leaks and full regulatory lineage is preserved

  Rule: Local pre-LLM masking and visual redaction must enforce a strict fail-closed gate

    @smoke @critical @security
    Scenario: Mask text PII and pixel-redact PDF images locally before LLM inference
      Given an incoming email and 15-page PDF contain client name "Johnathan Doe", IBAN "CH9300762011623852957", and RM email "rm.smith@bank.com"
      When the local pre-LLM masking pipeline processes the payload inside the bank VPC
      Then text PII should be replaced with deterministic tokens "<CLIENT_NAME_1>", "<CLIENT_ACCOUNT_1>", and "<RM_EMAIL_1>" stored in the encrypted ephemeral token vault
      And corresponding PDF bounding boxes should be solid black-boxed on the page images before VLM inference
      And downstream Core Banking API calls should re-hydrate the tokens only inside the secure VPC

    @critical @security
    Scenario: Abort external LLM egress when the fail-closed verifier detects residual PII or masker failure
      Given the local pre-LLM masking pipeline errors, times out, or leaves residual unmasked PII in an outbound payload
      When the secondary local verifier inspects the payload prior to LLM egress
      Then the external LLM call must be immediately aborted
      And the trade must be routed to local-only processing or human review

  Rule: Memory, Mistake Ledgers, and Golden Datasets must contain zero client PII

    @security
    Scenario: Scrub PII before storing entries in Counterparty Memory, Mistake Ledger, or Golden Datasets
      Given a 4-eyes verified correction or historical trade is queued for Counterparty Memory or Golden Dataset storage
      When the storage sanitization check runs
      Then zero client names, account numbers, IBANs, or client-attributable trade details may be persisted

  Rule: Every trade must maintain an immutable 7-year source-to-booking audit trail

    @audit @critical
    Scenario: Record complete immutable lineage from raw email to Core Banking booking ID
      Given a trade completes ingestion, extraction, validation, Maker review, and 4-eyes Checker release
      When the trade is booked in Temenos T24 with booking ID "T24-BK-99812"
      Then the immutable append-only audit log must link raw email and attachment SHA-256 hashes, extracted JSON and citations, T24 check responses, Maker overrides, Checker release, and "T24-BK-99812"
      And the audit record must be retained for at least 7 years
