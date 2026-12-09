@security @guardrails @privacy @phase1
Feature: AI Security & OWASP LLM Safeguards
  As a Security Architect and Compliance Officer
  I want strict architectural controls against prompt injection, data exfiltration, excessive agency, insecure tool use, harmful content, and sensitive-data disclosure
  So that untrusted broker documents or model outputs can never compromise Core Banking or leak client data

  Rule: Direct and indirect prompt injections must never alter schema contracts, memory, or extracted values

    @critical @security
    Scenario: Reject schema-breaking or injected instructions via guided JSON decoding and Pydantic validation
      Given a broker PDF contains an embedded instruction-override prompt injection payload attempting to alter "notional" and "instrument_type"
      When the Multimodal Extraction Agent processes the document through vLLM guided decoding and Pydantic v2 validation
      Then arbitrary schema keys or invalid enum values must be rejected
      And any value not grounded by a verbatim_text_span inside its bounding box must be flagged "BAD_CITATION" and blocked from Auto-Stage

    @security @4eyes
    Scenario: Prevent indirect prompt injection from poisoning Counterparty Memory
      Given an Operations Maker attempts to save a correction containing instruction-like text into the review diff
      When the Maker stages the trade without 4-eyes Checker release
      Then the unverified diff must not be indexed into counterparty_memory_hint
      And only Checker-released, PII-scrubbed structural hints may enter Counterparty Memory

  Rule: The AI model must have zero external egress, zero direct tool access, and zero autonomous booking agency

    @critical @security
    Scenario: Enforce zero direct tool/SQL/T24 access and prevent excessive agency
      Given the VLM emits a canonical extraction payload and a pre-drafted discrepancy email
      When the payload reaches the Flowable BPMN orchestration layer
      Then the VLM must have zero direct access to execute SQL queries, Temenos T24 APIs, or SMTP email sending
      And Temenos T24 booking must remain blocked until a 4-eyes Checker with checker_id not equal to maker_id releases the trade
      And pre-drafted discrepancy emails must require explicit Maker or Checker approval before sending

    @security
    Scenario: Block harmful or off-policy content in pre-drafted broker and RM query emails
      Given a discrepancy triggers generation of a pre-drafted broker query email
      When the email draft is validated against domain-constrained templates and policy checks
      Then off-policy language, unmasked PII, and external URLs or tracking images must be blocked
      And the draft must remain editable in the Operations Workbench prior to human approval

  Rule: Browser sessions and air-gapped inference nodes must prevent data exfiltration and sensitive-data disclosure

    @security
    Scenario: Keep OIDC tokens off browser storage and block external egress from GPU and data subnets
      Given an Operations Maker authenticates to the Operations Workbench via Keycloak OIDC
      When the session is established and a document is processed on the GPU inference cluster
      Then access and refresh tokens must be stored only in server-managed HttpOnly Secure SameSite=Strict cookies
      And the GPU and data subnets must block all outbound internet egress via zero-egress network policies
