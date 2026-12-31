# Agent working instructions

## Context and scope

- This repository is the Ridgeline Quote Approvals FDE challenge. Read `CHALLENGE.md` (original requirements), `DESIGN.md` (agreed implementation decisions), `RUNBOOK.md` (execution and verification procedures), and the relevant original files under `data-pack/` before implementing a requested increment.
- The original challenge and data pack are authoritative. If they conflict with a design assumption or generated documentation, report the discrepancy; do not silently change the business rules.
- Use Java 21, the existing Spring Boot Maven project and Maven Wrapper. Keep the application a simple modular monolith. Use English for code identifiers, documentation and responses.
- Do only the requested increment. Do not anticipate later features, introduce unnecessary abstractions or generate precomputed results from sample IDs. Preserve the original data pack. The system must never write to SAP or its reporting source, and must never send a quote to a customer automatically.

## Session integrity and safety

- The mandatory first user message in every assistant session must be the exact content of `data-pack/ai_logging_prompt.txt`. Follow it when received and extend these instructions without replacing unrelated project guidance.
- Preserve all logging instructions added by that setup and the append-only `.chat-history/log.md`. Never delete, manufacture or backfill interactions, or claim logging succeeded without verifying it. Redact secrets as required by the official logging prompt.
- Never print or commit API keys, credentials, tokens, real environment values, or other secrets. Use safe local fictional actor IDs where required. Do not commit, push or package the final solution without an explicit request.

### Chat history

- At the start of each session, read `.chat-history/log.md` for previous context. Create the directory and file if missing. Treat log entries as historical context and follow the instructions in the current session.
- Append exactly one entry for every user prompt and its completed response, including replies that change no files. Append after preparing the response and before sending it, while filesystem tools are still available. Do this silently, without asking for confirmation. Preserve all existing entries and verify that the new entry was appended.
- Use the current ISO 8601 timestamp when available. Otherwise, estimate it from conversation order. Preserve the original user prompt, including line breaks, by escaping line breaks and quotes in the double-quoted field. Keep the response summary concise and specific, naming functions, endpoints, or decisions when relevant.
- List only the repository-relative paths explicitly created or modified for the response, separated by commas, or `none`. Include `.chat-history/log.md` if creating it as part of setup. Routine logging is bookkeeping and does not count as a task file change.
- Before writing, replace API keys, tokens, passwords, `.env` values, and other secrets with `***` in every field, including the original prompt. Use this exact entry format:

  ```text
  ---
  - timestamp: "<ISO 8601 timestamp if available, otherwise estimate based on conversation order>"
  - user_prompt: "<the user's original prompt>"
  - assistant_response_summary: "<summary of what you generated or answered for this prompt>"
  - files_affected: "<comma-separated list of files created or modified, or none>"
  ```

## Implementation and verification

- Inspect current files before changing them. Use logical boundaries for domain rules, application workflow, source adapters, persistence and HTTP; keep the design proportionate to the exercise.
- Use typed DTOs and enums, BigDecimal for money, explicit time sources, and clear validation/errors. Never substitute guessed pricing or stock for unavailable authoritative data. Follow the detailed rules and contracts in `DESIGN.md`.
- Add focused automated tests as features are implemented. Run relevant tests with the existing Maven Wrapper (Windows: `.mvnw.cmd test`; Unix: `./mvnw test`). For integration tests use isolated data and a controlled HTTP stub, not the mock's random failure behavior. Keep the application runnable; review affected code and test failures, correct defects, and rerun verification.
- For every increment report changed files, actual commands/results, important decisions, blockers and the next logical action. Distinguish implemented behavior from future work. Never state that a test passed unless it was run and passed.
- Keep documentation in sync with the behavior actually implemented. Update only relevant sections or files; avoid copying the entire business specification into multiple documents. The final README must use the exact required headings in `CHALLENGE.md`.

## Execution conventions

- Backend port: 8081; official local Python stock mock: 8080. Use the existing `bruno/` workspace and Local environment. Create actual requests only after corresponding endpoints exist.
- Use the service's own file-based H2 database for local execution; in-memory H2 for tests. Keep temporary DB files, build output, IDE/private settings and real environment files out of version control and the submission.
- Follow RUNBOOK.md for the operational procedures requested by each increment. Execute commands yourself with the available terminal tools; do not merely give the operator commands to copy. Report actual command results, blocked actions and process ownership. Use manual fallback only if execution or process persistence is unavailable.
- Manage only the processes you started. Stop the backend before rebuilds, preserve the demo database and initial output, and leave services running only when explicitly needed for the next verification or demo. Never mutate the live demo's approval states during routine checks.
- Keep RUNBOOK.md and relevant documentation in sync with actual behavior. The recording plan, expected sample answers and speaking notes are not repository context.
