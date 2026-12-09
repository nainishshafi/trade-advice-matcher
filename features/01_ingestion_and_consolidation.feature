@ingestion @phase1
Feature: Email Ingestion, Thread Consolidation & Entity Linking
  As a Back-Office Operations System
  I want to ingest shared mailbox messages, consolidate email chains, deduplicate attachments, and link them to client portfolios and RM blotters
  So that downstream extraction operates on the latest, complete, and idempotent trade context

  Background:
    Given the shared back-office mailbox is monitored for incoming trade advices
    And the RM pre-trade blotter contains an active order ticket "RM-TKT-1001" for client portfolio "PF-88421"

  @smoke @critical
  Scenario: Consolidate a multi-reply email thread and link to RM blotter and portfolio
    Given an initial RM order email with Message-ID "<msg-001@bank.internal>" for portfolio "PF-88421" and ticket "RM-TKT-1001"
    And a broker reply email referencing In-Reply-To "<msg-001@bank.internal>" with an attached execution advice PDF "advice_v1.pdf"
    When the ingestion agent processes the mailbox messages
    Then both emails should be grouped into a single consolidated trade thread
    And the thread should be linked to client portfolio "PF-88421" and RM blotter ticket "RM-TKT-1001"

  @critical
  Scenario: Deduplicate identical attachments by SHA-256 while preserving the latest amended version
    Given an email thread contains "advice_v1.pdf" with SHA-256 hash "hash-aaa"
    And a forwarded message in the same thread re-attaches "advice_v1_copy.pdf" with identical SHA-256 hash "hash-aaa"
    And a subsequent broker amendment email attaches "advice_v2_amended.pdf" with SHA-256 hash "hash-bbb"
    When the ingestion agent deduplicates thread attachments
    Then only one copy of the file with SHA-256 hash "hash-aaa" should be retained
    And "advice_v2_amended.pdf" with hash "hash-bbb" should be marked as the latest active execution advice

  @resilience @idempotency
  Scenario: Re-processing the same email and attachment is idempotent
    Given the email with Message-ID "<msg-002@broker.com>" and attachment hash "hash-ccc" has already been ingested as trade case "TC-500"
    When the same email and attachment are delivered again by a mailbox webhook retry
    Then the system should recognize the duplicate ingestion key
    And no duplicate trade case or Core Banking staged trade should be created
