# Ridgeline Quote Approvals — implementation decisions

## Scope and authority

This document is the agreed implementation plan, not implemented behavior or a replacement for the requirements. The original `CHALLENGE.md` and unchanged `data-pack/` are the source of truth for business rules, input formats, stock behavior and acceptance criteria. Use the original files, not recreated fixtures or hardcoded sample results. The service takes structured quote drafts from another team's extraction system; it does not implement an LLM, extraction, RAG, logistics, SAP writes, or automatic customer delivery.

Ridgeline's bottleneck is that about 30% of quotes wait 4–6 hours for regional-manager discount approval. Automate pricing, stock checks, routing and backup identification; surface uncertainty early and retain human sign-off. Provide a visible queue and audit trail. Do not claim measured latency improvement without production data or bypass human approval.

## Architecture and execution

- Java 21, the existing Spring Boot Maven project, Maven Wrapper, Spring Web, Spring Data JPA, Validation and H2. Preserve the existing compatible dependency versions; add only necessary libraries (a robust CSV parser such as Apache Commons CSV).
- One web application, backend port 8081. At startup, an ApplicationRunner (or similarly simple equivalent) invokes a reusable import service, processes the source drafts, persists initial results/workflows, and writes `outputs/routing_results.json`. The same application then exposes review endpoints. No extra ingestion API, batch framework, broker or separate service.
- Configurable input/reporting/policy/output paths, stock base URL, timeout/retry settings, business reference clock, H2 location, and import enablement. Local defaults: H2 file `./data/ridgeline`, external validated policy `config/approval-policy.yaml`, stock base URL `http://localhost:8080`. Keep example configuration simple. Disable import when appropriate in tests, use isolated in-memory H2 and deterministic HTTP stubs.
- Keep the original CSV snapshot read-only. Read once and index in memory for this MVP. Use a real CSV parser supporting quoted fields, commas and blank optional fields. In production, consider a read-only reporting DB adapter or an atomically refreshed, versioned local snapshot when scale/freshness justifies it.
- Use a file-based H2 database owned by this service for calculated quote details, routing results, workflows and audit. In production, use a durable transactional database such as PostgreSQL, versioned schema, backups and recovery. Process drafts independently rather than in one long transaction; retries/restarts must not reopen terminal workflows.
- Keep input/source integrations, pricing/rules, workflow, persistence and controllers/DTOs logically separate without excessive layering.

## Source data and validation

The pack contains `draft_quotes.json` (root object `drafts`), `reporting_db/products.csv`, `customers.csv`, `contract_prices.csv`, `approvers.csv`, `export_metadata.json`, `approval_rules.md`, `stock_api.md`, `mock_stock_api.py`, `stock_fixture.json`, and the logging prompt. Inspect exact headers and input fields from the originals.

- Use the policy's sample reference time: **2026-10-12T09:30:00-05:00** (Central). Inject a configurable business clock. Use a real execution clock for receipt/audit timestamps; fixtures' created_at is the simulation proxy for receipt times, not the audit clock.
- Parse structures into typed models. Validate required IDs, nonempty lines, positive quantities, proposed_discount_pct in [0, 100] and extraction_confidence in [0, 1]; verify customer/product existence in reporting. Detect low confidence (strictly below 0.85) at validation, before pricing/stock. Low confidence is a review flag, not a malformed input or a rejected quote.
- Unknown customer/product or structurally invalid/unpriceable draft: fail that draft visibly, with a clear error; do not invent numbers or create a normal approval request. Continue other valid drafts where feasible. The provided ten drafts are structurally valid. Do not invent another routing output status for invalid or unresolvable inputs.
- Validate snapshot loading and indexing assumptions. Do not split CSV strings on commas, infer unknown prices from descriptions, or use floating point for USD.

## Duplicate detection and idempotency

Check before expensive source calls. A different draft with the same RFQ ID and the same structured lines received within the previous 24 hours is a duplicate. This is the finalized implementation interpretation of the policy:

- Validate positive, unique line identifiers within a draft. Sort the typed lines by line identifier and compare every field (line, part_number, description, quantity, unit, extraction_confidence). Compare numeric fields by mathematical value, not decimal scale or spelling (e.g. 2 and 2.0 match); compare string fields exactly. Raw JSON formatting, field order and line-array order do not affect equality. Do not use approximate text matching or extra case/whitespace normalization.
- For deduplication, compare prior persisted receipts with the same RFQ and canonical lines. Use UTC/offset-aware timestamps: created_at is the sample proxy for receipt time; use actual receipt timestamps in production. A prior receipt qualifies if its time is at or before the incoming receipt and the elapsed time is at most 24 hours, inclusive. If there are multiple qualifying matches, use the most recent, breaking equal-time ties by stable processing order. If a matched receipt is itself a duplicate, retain its original draft ID.
- Do not create another workflow for duplicates. Record the event and return the original draft ID in duplicate_of. A repeated draft_id is idempotent: return its previously persisted initial routing result, never reclassify it as a duplicate of itself and never reset approval state. Document this interpretation of "same lines" and the receipt-time window.

## Pricing

For each line, obtain list price and the customer's applicable contract price from reporting. A contract is valid when valid_from ≤ business date ≤ valid_to (inclusive). Use the contract if valid, otherwise list. An expired contract produces a line-level specialist flag. A future contract is not applicable; do not invent an expiration flag for it.

- List total = sum(quantity × list price).
- Base total = sum(quantity × applicable unit price).
- Calculated net total = base total × (1 − proposed_discount_pct / 100).
- Payable net total = calculated net total truncated to two decimals.
- Effective discount percentage = 100 × (1 − payable net total / list total).
- Use BigDecimal throughout and retain full calculation precision until the final payable net amount. For nonnegative USD, truncate the final net total to two decimals with RoundingMode.DOWN in the customer's favor. Do not round individual line prices or amounts. Use that same payable net amount in the effective-discount formula and net-total tier comparison. Compare the unrounded effective-discount ratio to policy thresholds using exact BigDecimal cross-multiplication; never use the displayed percentage to select a tier. Round only the output effective_discount_pct to two decimals using RoundingMode.HALF_UP. This is a finalized implementation decision; document the interpretation.
- If authoritative pricing is unavailable or the ratio cannot be calculated, fail visibly rather than fabricate values. Stale reporting (export age strictly over 36 hours) is a whole-quote review flag when pricing can still be calculated. The original reporting snapshot is not stale at the reference time.

## Stock checks

Use the official HTTP mock, never read `stock_fixture.json` as the service's stock integration. Base URL is configurable; locally the mock listens on port 8080. Use the single-part or batch endpoint (max 50 part numbers) as described in `data-pack/stock_api.md`. Reuse stock responses within processing when useful; avoid unnecessary network calls.

- Apply configurable 1-second connection and 2-second request timeouts; three total attempts on transient failures such as 503 and timeouts, with 250ms and 500ms bounded backoff. A controlled exhausted-failure scenario must set STOCK_UNAVAILABLE rather than block all processing or guess stock. If using a valid mock retry hint, cap it at 2 seconds. Do not retry a known not_found response unnecessarily.
- Distinguish not found from zero stock. Flag stock missing/not found, all warehouses zero, stale stock (age strictly over 24 hours), and unavailable stock after exhausted retries.
- Do not implement inventory reservation, allocation, shipping logistics, or a new rule requiring a single warehouse to cover the full quantity. Specialist resolves missing/uncertain stock and decides backorder/substitution/removal as appropriate.
- Baseline: set MOCK_FAILURE_RATE=0. For a controlled failure demo/test use MOCK_FAILURE_RATE=1 (or a deterministic stub), with isolated DB/output if reprocessing, then restore baseline. Do not mutate the official fixture.

## Review flags and policy

Use stable internal categories: LOW_EXTRACTION_CONFIDENCE, EXPIRED_CONTRACT, OUT_OF_STOCK, STOCK_NOT_FOUND, STOCK_UNAVAILABLE, STALE_STOCK, STALE_PRICING. Each flag has a type, nullable line identifier and useful detail. Each relevant component contributes flags. At the external output boundary serialize only {line, reason}; line=null denotes a quote-level issue. Empty flags are [].

Configure thresholds and freshness/duplicate windows in an external JSON or YAML policy file, not embedded in domain branching constants. Keep rule configuration simple and validated. Resolve available approvers and backup IDs only from reporting data, with inclusive out-of-office dates.

Decision precedence, highest tier first:
1. Effective discount >25% → VP of Sales.
2. Effective discount >15% and ≤25%, OR net total ≥ USD 25,000 → regional manager for the customer's region.
3. Otherwise (discount ≤15% and net total < USD 25,000) → specialist only.

If the required approver is absent, use their configured direct backup. The assigned actor may have a different role (e.g. sales operations director); authorization follows the actual assigned ID. If the primary approver or valid backup cannot be resolved, report an unresolved routing error for human intervention rather than authorize an arbitrary user. Do not add another external status. Audit the primary approver, assignment, reason and date. Do not hardcode employee IDs or outcomes based on the sample.

## Human workflow and API

Keep approval tier/assigned approver independent of mutable workflow status. Output describes the initial routing classification; it does not become APPROVED/REJECTED after an API action.

- Every normal quote starts PENDING_SPECIALIST. Any authorized quote specialist can review the queue. A specialist signs off before any elevated approval; if specialist-only, transition to APPROVED, otherwise transition to PENDING_APPROVER.
- Only the resolved assigned approver (including backup) may approve/reject the elevated stage. An authorized actor may reject while pending. APPROVED and REJECTED are terminal and persist across restart. Duplicates have no new workflow.
- Flags are visible to the specialist. The MVP does not require itemized acknowledgement; production should support explicit resolution/confirmation, rationale and versioned edits. Editing is a permitted stub: explain that a changed quote needs repricing, rerouting and new approvals for the revised version.
- A request header `X-User-Id` is a deliberately simple authentication stub using known actor IDs in approvers.csv. Enforce authorization server-side. Missing/unknown actor: 401; known but unauthorized actor: 403; quote absent: 404; invalid state/repeated terminal action: 409. Production: SSO/OIDC, identity-based RBAC/ABAC, scoped access and authenticated audit.
- API: GET /quotes (optional status filter), GET /quotes/{draftId}, POST /quotes/{draftId}/approve, POST /quotes/{draftId}/reject. Show flags, tier, status, assignment and necessary pricing details. Expose quote audit via GET /quotes/{draftId}/audit. Approve/reject requests need no required body. Specialists may view their review queue/details/history; elevated approvers can see only their assigned quotes, including terminal history as appropriate. Do not expose a general actor directory.
- Keep mutation + audit in the same transaction where practical. Persist who, what, when, before/after status, routing and backup details, duplicate detection, and before/after values if edits exist. Record system processing as system actions. Persist actual receipt/routing/state transition timestamps. State duration is waiting plus review; separating both requires additional instrumentation. Robust lost-quote recovery and distributed double-approval prevention can be explained if not built.

## Output contract

Write `outputs/routing_results.json` on processing the sample drafts: one result for each of the ten input drafts, in original order, using initial persisted routing results. Exact external keys and values are defined in CHALLENGE.md.

- status: specialist_only, approver_required, or duplicate; never substitute workflow state.
- net_total: payable USD, two decimals; effective_discount_pct: numeric percentage, two decimals in output; approver_id: elevated assigned/backup actor or null.
- specialist_review_flags: list of {line, reason}; use [] when none.
- duplicate_of: original draft ID or null; for duplicate output use null net_total, effective_discount_pct and approver_id, empty flags.
- Preserve nulls rather than omitting required fields. No precomputed sample responses or sample-ID branching. Independently verify the real result against the evaluator's expected results during demonstration.

## Tests, production and delivery

Mandatory tests: at least one for each tier, backup and duplicate detection. Include boundary/precedence tests, low-confidence validation vs malformed input, expired contract, freshness/unavailable + retries, idempotency, role/state restrictions and audit where feasible. Prioritize acceptance criteria over optional polish. Run real tests and demonstrate actual results. Use controlled stubs and isolated storage in tests rather than random mock failures.

Production explanation: deploy with private access to reporting snapshot and hourly stock API, read-only SAP integration, separate transactional store, durable intake/recovery and idempotency, SSO and protected audit. Measure draft-to-approval P50/P95, queue/state duration, backup utilization, retry/timeouts, stale data, flags and compliance; agree SLA with the client before defining notifications/escalation. Maintain versioned validated approval rules, authorized changes and rule audit without code release. Two more weeks: prioritize real identity, edit/versioning, recoverable intake, operational metrics and a pilot; add SLA notifications/queue improvements based on findings. A scheduled inbox poller is an optional evolution, not current scope.

README must have the exact six headings in CHALLENGE.md, working commands, and Mermaid production diagram. Keep the initial routing output unchanged after human workflow actions. Ensure .chat-history/log.md, original source files, README, code, tests, and real output are included in the submission. Use .env.example if environment variables are introduced; list names without secret values. Exclude .env, generated DBs, build output, IDE data and credentials. No OpenAPI/Swagger or other extras at the expense of requirements.
