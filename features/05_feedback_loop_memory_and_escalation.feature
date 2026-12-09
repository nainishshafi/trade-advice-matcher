@feedback-loop @memory @escalation @phase3
Feature: Closed Feedback Loop, Memory Poisoning Prevention & Failure Escalation
  As a Platform & Operations Team
  I want only 4-eyes verified corrections to enter Counterparty Memory, human mistakes to loop back safely, and recurring failures to trigger circuit breakers and template quarantine
  So that STP rates improve continuously without poisoning agent memory or burning tokens

  Rule: Unverified Maker overrides must never poison Counterparty Memory or the Golden Dataset

    @critical
    Scenario: Gate Counterparty Memory promotion behind 4-Eyes Checker Release
      Given Maker "maker_alice" overrides "price_or_level" for issuer template "TPL-ISSUER-X"
      And the trade has not yet been released by a 4-Eyes Checker
      When the memory indexing pipeline evaluates the override
      Then the override must not be promoted to Counterparty Memory or the Golden Dataset
      When Checker "checker_bob" independently verifies and releases the override
      Then the anonymized structural hint should be indexed in Counterparty Memory under "TPL-ISSUER-X"
      And an "AGENT_EXTRACTION_ERROR" record should be appended to the Episodic Mistake Ledger

  Rule: Checker rejections of Maker decisions must loop back as inline warnings and risk escalations

    @critical
    Scenario: Loop back MAKER_EVALUATION_ERROR with inline UI warnings and rubber-stamping detection
      Given Maker "maker_alice" approves an Amber field "observation_frequency" on template "TPL-ISSUER-Y" below the minimum dwell-time threshold
      When Checker "checker_bob" rejects and corrects "observation_frequency"
      Then the system should record a "MAKER_EVALUATION_ERROR" in the Mistake Ledger with the Maker-vs-Checker diff
      And trigger an immediate rubber-stamping alert for "maker_alice"
      And future trades matching "TPL-ISSUER-Y" and "observation_frequency" should display an inline contextual warning in the Maker UI
      And the field's confidence threshold should be tightened with Auto-Stage disabled until error rates stabilize

  Rule: Recurring failures must trigger per-trade circuit breakers, template auto-quarantine, and supervised burn-in

    @resilience @critical
    Scenario: Enforce per-trade retry circuit breaker at maximum 3 attempts
      Given extraction or schema-repair fails repeatedly on trade "TC-777"
      When the automated retry count reaches 3 attempts
      Then the system must immediately halt further agent retries for "TC-777"
      And preserve partial extractions and error traces
      And route "TC-777" to the Annotated Exception Queue

    @resilience @critical
    Scenario: Auto-quarantine a template on False Auto-Stage or failure threshold breach and require burn-in to re-enable
      Given issuer template "TPL-BROKER-Z" experiences a False Auto-Stage event or breaches the rolling failure threshold
      When the continuous failure monitor evaluates "TPL-BROKER-Z"
      Then Auto-Stage must be immediately quarantined for "TPL-BROKER-Z"
      And all matching trades must be forced to human review with an alert to Platform Engineering & Ops
      And Auto-Stage cannot be re-enabled until the remediated template passes the Offline Golden Dataset Gate and completes 20 consecutive zero-error Maker-verified trades
