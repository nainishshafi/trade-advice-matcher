@templates @evals @phase2 @phase3
Feature: UI-Configurable Source Templates & Automated AI Evaluation Gates
  As an Operations Lead and Platform Engineer
  I want to configure source-to-Core-Banking templates via a 4-eyes UI workflow and enforce offline/online AI evaluation gates
  So that new broker formats onboard safely and model/prompt updates never cause silent regressions

  Rule: Source-mapping templates map heterogeneous broker layouts into the fixed Core Banking contract via 4-eyes approval

    @templates
    Scenario: Publish a new broker source-mapping template through draft, dry-run, and 4-eyes approval
      Given an Operations Lead creates a draft source-mapping template "TPL-BROKER-NEW" mapping "Net Consideration" to Core Banking "settlement_amount"
      When the Operations Lead runs a Golden Sample dry-run test and all schema and math guards pass
      And submits the template for 4-eyes admin approval
      Then a second authorized Admin must approve the template before it is version-published
      And the published template supports one-click rollback to the previous version

  Rule: Offline Golden Dataset CI/CD gates block deployment on accuracy, guardrail, or latency regressions

    @evals @critical
    Scenario Outline: Block candidate deployment when CI/CD evaluation gates fail
      Given a candidate prompt, model, or rule change is evaluated against the versioned Golden Dataset
      When the evaluation reports <regression_condition>
      Then the CI/CD deployment gate must block promotion to production

      Examples:
        | regression_condition                                                |
        | Critical-field normalized Exact Match drops below baseline          |
        | Bounding-box citation recall drops below baseline                   |
        | Any adversarial guardrail test case leaks past deterministic guards |
        | End-to-end P95 latency exceeds 45 seconds SLA                       |
        | McNemar paired test p-value is >= 0.05 against production           |

  Rule: Online telemetry tracks citation non-usage and token anomalies

    @evals
    Scenario: Track citation non-usage and alert on token retry spikes
      Given the extraction pipeline processes live trades
      When any agent task emits an output without a citation or ignores a retrieved Counterparty Memory hint
      Then telemetry must increment "tasks_missing_citation" or "tasks_ignoring_citation" by stage and template
      And if retry_token_ratio exceeds 5.0%, an automated token-spike alert must be raised
