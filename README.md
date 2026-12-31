# Ridgeline Quote Approvals

## Repository

[GitHub repository](https://github.com/Gtestino92/ridgeline-quote-approvals-fullstack-fde)

## How to Run

Use Java 21 and Python 3.9 or later. Run the commands from the repository root.

Start the stock mock in one PowerShell terminal.

```powershell
$env:MOCK_FAILURE_RATE = "0"
python .\data-pack\mock_stock_api.py
```

Start the service in a second terminal. Startup imports the original drafts and writes [routing_results.json](outputs/routing_results.json). Workflows and audit events persist in `data/ridgeline.mv.db`.

```powershell
.\mvnw.cmd spring-boot:run
```

List pending reviews or run the test suite.

```powershell
curl.exe -sS -H "X-User-Id: S01" "http://127.0.0.1:8081/quotes?status=PENDING_SPECIALIST"
.\mvnw.cmd test
```

Use `./mvnw` and `MOCK_FAILURE_RATE=0 python3 data-pack/mock_stock_api.py` on Linux or macOS. For the demo, open the [Bruno workspace](bruno/workspace.yml), select the `local` environment, and start with the read-only requests. See the [runbook](RUNBOOK.md) for the approval sequence.

## Approach

- Read the nightly reporting export as CSV and check stock in batches against the read-only HTTP API. Use valid contract prices inclusive of their start and end dates. Otherwise use list prices and flag expired contracts for review. Apply the proposed discount after adding up the applicable line prices.
- Truncate the final USD net total to cents. Calculate effective discount against the full list total, including any contract savings. Compare the exact ratio against the thresholds in [approval-policy.yaml](config/approval-policy.yaml) and round the displayed percentage to two decimals.
- Over 25% goes to the VP. Over 15% through 25%, or a net total of at least $25,000, goes to the regional manager unless the VP rule applies. Otherwise specialist sign-off is sufficient. Use the assigned approver’s direct backup when the primary is out.
- **The decision that matters most is to keep specialist sign-off mandatory.** Automating the routing removes the search for the right approver while preserving human review of every quote. Low-confidence lines and data flags appear in that review. Approving in this service records a decision. Customer delivery is outside the workflow.
- The MVP uses a local stock mock, file-backed H2, and a fictional actor ID header for authentication. Quote editing is deferred. In production, an edit would create a new version, record the changed fields, reprice and recheck stock, then reroute it for fresh approvals.

## Reliability

- Stock calls use a one-second connection timeout and a two-second request deadline. Transient failures get up to three attempts with backoff. On exhaustion the quote carries a stock-unavailable flag and remains reviewable. Missing and zero stock have separate flags. Stock older than 24 hours and reporting older than 36 hours are flagged. A quote with unavailable authoritative pricing stays out of the approval queue.
- The same draft ID reuses its initial result and existing workflow. A business duplicate matches the RFQ ID and all structured line fields within the inclusive 24-hour source receipt window. Line order and decimal scale do not affect equality. Duplicate chains point to the original draft and create no additional workflow.
- Specialists review drafts first. Only the assigned actor can act on an elevated quote after specialist sign-off. The review API records each successful decision with its actor, timestamp, and status change in the same transaction. The startup JSON continues to describe the initial routing after human actions.
- Tests cover all approval tiers, primary and backup assignment, price and freshness boundaries, exhausted stock retries, duplicate detection, reimport, role restrictions, and concurrent decisions. The tests use isolated H2 instances and controlled HTTP stubs.

## Production

```mermaid
flowchart LR
    Extraction["RFQ extraction service"] --> Intake["Durable draft intake"]
    Intake --> Service["Quote approvals service"]
    SAP["On-premises SAP"] --> Reporting["Nightly reporting database"]
    Reporting -->|Read-only prices and customer data| Service
    Stock["Hourly stock API"] -->|Read-only availability| Service
    Reviewers["Specialists and approvers"] --> SSO["Company SSO"]
    SSO -->|Authenticated review API| Service
    Rules["Versioned approval rules"] --> Service
    Service --> Store["PostgreSQL quotes, workflows and audit"]
    Service --> Metrics["Metrics and alerts"]
```

- Deploy one service with private network access to the reporting database and stock API. Use a durable, replayable intake and a separate PostgreSQL store with backups. Authenticate through company SSO, enforce role and assignment checks, and protect audit records.
- Measure draft-to-approval time at P50 and P95, plus queue age and time in each stage. Monitor stock retries and timeouts, stale data, backup use, and missing approvals. Agree on alert thresholds with Ridgeline.
- Let authorized operations staff publish validated, versioned policy changes without a code release. Audit who made each change and which rule version routed each quote. Support rollback to a previous version.
- With two more weeks, add SSO, versioned edit and repricing, recoverable intake, and operational dashboards. Pilot with one region and measure approval time before expanding.
