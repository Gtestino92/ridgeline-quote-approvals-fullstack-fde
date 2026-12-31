# Ridgeline local execution runbook

Prepared operating instructions, not implementation or verified results. Follow AGENTS.md, CHALLENGE.md and DESIGN.md; the original challenge and data-pack are authoritative. Run only the procedure appropriate to the current increment. Commands below are for Windows PowerShell from the repository root unless noted. Adapt to the available shell; verify actual results, not assumptions.

## Initial setup

- The operator must send the exact content of data-pack/ai_logging_prompt.txt as the first message of every assistant session. Do not replace or fabricate logging. Verify the actual entry after setup.
- Optional operator clipboard fallback: `Get-Content .\data-pack\ai_logging_prompt.txt -Raw -Encoding UTF8 | Set-Clipboard`.
- Inspect the existing Java 21/Maven bootstrap, Git status and required source files. No business implementation during readiness review.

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

Backend port 8081; H2 file ./data/ridgeline. Wait for readiness and completed startup import, not merely an open port. Inspect logs and the actual generated output.

```powershell
$r = Get-Content .\outputs\routing_results.json -Raw | ConvertFrom-Json
$r.Count
$r | Format-Table draft_id,status,net_total,effective_discount_pct,approver_id,duplicate_of
```

Show all ten rows in original order and relevant flags. Report real results, warnings and PIDs/logs. Never hardcode sample outcomes. Stop only your backend before subsequent builds; keep the correctly configured mock running when needed. Preserve the demo DB and original routing output; no resetting or approving/rejecting demo data.

## Read-only API verification

After review API implementation, restart backend against the existing DB and healthy mock; wait for startup/import. Verify GET /quotes using a fictional specialist from reporting and the appropriate X-User-Id header. Confirm initial routing output remains unchanged after restart. Stop backend before code changes. Do not mutate approval states here.

```powershell
curl.exe -sS -i -H "X-User-Id: S01" http://localhost:8081/quotes
```

Verify full acceptance with tests and isolation for failure cases. For a failure demo use an isolated environment, deterministic stub or deliberate failure-rate setting of 1; restore baseline 0 afterwards. Never use random failures as proof of retry behavior.

## Live demo preparation

Create essential requests in the existing Bruno collection and Local environment (baseUrl http://localhost:8081). Validate identities and eligibility against reporting data. Start/verify both services as in import verification; show real output and read-only GET; leave services running for the operator's demo. Do not approve/reject the demo in advance. If process persistence is unsupported, report exactly what is blocked and give the fallback commands.

If Bruno fails during the actual live demo, execute the operator's requested sequence using curl and show responses. Inspect current workflow state first to avoid replaying already committed approvals.

```powershell
$b = "http://localhost:8081"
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
