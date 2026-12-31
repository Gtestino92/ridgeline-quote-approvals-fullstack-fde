# Ridgeline local execution runbook

Prepared operating instructions, not implementation or verified results. Follow AGENTS.md, CHALLENGE.md and DESIGN.md; the original challenge and data-pack are authoritative. Run only the procedure appropriate to the current increment. Commands below are for Windows PowerShell from the repository root unless noted. Adapt to the available shell; verify actual results, not assumptions.

## Initial setup

- The operator must send the exact content of data-pack/ai_logging_prompt.txt as the first message of every assistant session. Do not replace or fabricate logging. Verify the actual entry after setup.
- Optional operator clipboard fallback: `Get-Content .\data-pack\ai_logging_prompt.txt -Raw -Encoding UTF8 | Set-Clipboard`.
- Inspect the existing Java 21/Maven bootstrap, Git status and required source files. No business implementation during readiness review.

## Pricing, stock and routing verification

Run `.\mvnw.cmd test` from the repository root. The startup test uses in-memory H2, a controlled HTTP stock stub, and the original policy, reporting snapshot and drafts. The importer reports validation and processing errors per draft and continues processing the other drafts. An invalid policy, reporting snapshot or draft file stops startup.

For a local smoke check, start the stock mock and backend as described below. Wait for the `Draft import finished` summary and verify the JSON. The startup test also covers H2 persistence, audit records and reimport without reopening a workflow.

The payable net total is truncated once, after adding the exact line amounts and applying the proposed discount. Routing compares the effective discount using that payable total and exact arithmetic. The displayed effective discount is rounded to two decimals. Stock requests batch up to 50 distinct parts per call. Exhausted retries add a review flag and processing continues.

Local application defaults use port 8081 and file-based H2 at `./data/ridgeline`. The `ridgeline` settings in `application.yaml` control input paths, the business reference time, stock settings and startup processing. Set `ridgeline.import-enabled=false` for a context that does not need source loading.

The importer reuses a previously persisted draft ID without repricing or changing its workflow state. A business duplicate matches the RFQ ID and every structured line field after sorting by line ID and normalizing decimal scale. The inclusive receipt window ends at the incoming draft's source timestamp. The importer prefers the latest qualifying timestamp and then the latest persisted receipt at that timestamp. Duplicate chains retain the original draft ID. The audit uses actual execution time.

## Verification after each increment

Execute relevant commands yourself; report changed files, actual command/test results, warnings and blockers. Use the existing wrapper.

```powershell
git status --short
git diff --stat
git diff
.\mvnw.cmd test
```

For focused tests use the real class name with Maven's -Dtest option. Inspect untracked files, which do not appear in git diff. Full suite during reliability verification and after subsequent code changes. Never claim a test passed without execution. Use isolated in-memory H2, temporary output and controlled HTTP stubs in tests; do not alter real sample data or demo workflow states.

## Import verification

Start the official Python stock mock (Python 3.9+), then the backend. Use terminal/background facilities and record owned process IDs and logs; check ports before startup, never terminate unrelated services. The following are foreground fallback commands for separate terminal sessions:

```powershell
$env:MOCK_FAILURE_RATE = "0"
python .\data-pack\mock_stock_api.py
```

Verify GET http://localhost:8080/v1/health returns 200 with status ok. Confirm the mock started at failure rate zero; do not presume an existing listener is the correct process. Then:

```powershell
.\mvnw.cmd spring-boot:run
```

The backend uses port 8081 and the H2 file `./data/ridgeline`. Wait for the `Draft import finished: 10 results written` log and inspect the generated output. If any input lacks a persisted result, the importer skips export and retains any existing output. If export fails after a database commit, fix the destination and restart to regenerate the file from the stored results.

```powershell
$r = Get-Content .\outputs\routing_results.json -Raw | ConvertFrom-Json
$r.Count
$r | Format-Table draft_id,status,net_total,effective_discount_pct,approver_id,duplicate_of
```

Show all ten rows in original order and relevant flags. Verify that the duplicate points to its original and that the backup appears on the applicable manager routes. Shut down the backend gracefully and wait for Hikari to close H2. Restart it against the same H2 file and compare the output bytes. Confirm the startup log reports reuse of all ten stored results. Report real results, warnings and PIDs/logs. Stop only owned processes and keep the mock running only if the next authorized verification needs it. Preserve the demo DB and original routing output.

## Read-only API verification

Restart the backend against the existing DB and healthy mock, then wait for startup/import. Verify `GET /quotes` using a fictional specialist from reporting and the `X-User-Id` header. Confirm that the initial routing output remains unchanged after restart. Use only read requests against the demo database during this check.

```powershell
curl.exe -sS -i -H "X-User-Id: S01" http://127.0.0.1:8081/quotes
```

The review API supports `GET /quotes?status=PENDING_SPECIALIST`, `GET /quotes/{draftId}` and `GET /quotes/{draftId}/audit`. The `POST` actions at `/quotes/{draftId}/approve` and `/quotes/{draftId}/reject` take the same header and require no body. Run those actions in the isolated test suite until the live demo.

Verify full acceptance with tests and isolation for failure cases. For a failure demo use an isolated environment, deterministic stub or deliberate failure-rate setting of 1; restore baseline 0 afterwards. Never use random failures as proof of retry behavior.

## Live demo preparation

Open `bruno/workspace.yml` in Bruno and select the `local` environment. Run the `read-only` requests for setup verification. During the demo, run the numbered requests in order. The primary-manager denial should return HTTP 403. The `demo-write` requests change workflow state and belong in the live demo or an isolated database. Leave the verified services running for the operator's demo.

If Bruno fails during the actual live demo, execute the operator's requested sequence using curl and show responses. Inspect current workflow state first to avoid replaying already committed approvals.

```powershell
$b = "http://127.0.0.1:8081"
curl.exe -sS -i -H "X-User-Id: S01" "$b/quotes/DQ-24109"
curl.exe -sS -i -X POST -H "X-User-Id: S01" "$b/quotes/DQ-24101/approve"
curl.exe -sS -i -X POST -H "X-User-Id: S01" "$b/quotes/DQ-24106/approve"
curl.exe -sS -i -X POST -H "X-User-Id: U02" "$b/quotes/DQ-24106/approve"
curl.exe -sS -i -X POST -H "X-User-Id: U04" "$b/quotes/DQ-24106/approve"
curl.exe -sS -i -H "X-User-Id: S01" "$b/quotes/DQ-24106/audit"
```

## Delivery preparation and operator handoff

During the final documentation increment, if time allows, prepare a temporary PowerShell delivery script **outside** the repository. Do not execute it. Give its invocation path. It must use the repository root, fail on errors (including nonzero native command exits), verify required paths and the latest real log, stage only reviewed paths including .chat-history/log.md, display staged names and request operator confirmation, exclude .env, credentials, generated database/build files and private IDE files, commit, push, create the exact ZIP from committed HEAD and verify archive contents. Do not commit or push without explicit operator approval.

The operator invokes the script once after the last AI exchange actually appears in the log. If any later AI exchange occurs, include that new genuine entry and rebuild the archive. AI must never fabricate or backfill the log.

Manual contingency (review and stage only intended files; do not blindly use git add .; substitute verified paths for the placeholder):

```powershell
git status --short --untracked-files=all
git add -- <reviewed file paths>
git diff --cached --name-only
git ls-files .chat-history/log.md outputs/routing_results.json README.md
git commit -m "feat: implement ridgeline quote approvals"
git push -u origin HEAD
git archive --format=zip --prefix=ridgeline-quote-approvals/ -o ..\ridgeline-quote-approvals.zip HEAD
```

Before commit verify README exact headings/Mermaid, tests, original data pack, output, complete session log and source. If environment variables are used, include .env.example with names only; never include .env. Stop on any error. Verify ZIP contents and public remote. Operator submits the MP4 link and ZIP via the official form. Stop only owned services after the demo.
