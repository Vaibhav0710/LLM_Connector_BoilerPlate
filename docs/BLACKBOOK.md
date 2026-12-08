# Black book: LLM Connector

## Part 1: Project report

**Title.** LLM Connector: a cloneable Spring Boot service that puts many LLM providers behind one API, with token
budgets it enforces itself.

**Abstract.** Backend teams that use LLMs rewrite the same provider clients in every service and have no way to see
how many tokens they have left, because most providers expose no balance API. This project is a template service
that a team forks and runs next to its own services. It lists the configured models with their remaining daily and
monthly token budgets, and (in progress) forwards chat requests to OpenAI-compatible, Anthropic and Gemini APIs
through one request format. Usage of every call is recorded in a PostgreSQL ledger, and calls are refused with a
clear `429` once a budget is spent.

**Problem statement.** See [PRD.md](PRD.md#problem).

**Objectives.** One API for many providers; budgets enforced by the service; new providers by configuration only;
safe defaults for keys and network exposure; easy to clone and run.

**Scope.** Text chat (JSON and SSE streaming), model listing with budgets, three wire protocols. Out of scope:
money-based billing, user accounts, fallbacks, tool calling, images, embeddings.

**Methodology.** Agreed design first (brainstorm and written plan, 2026-12-05), then strictly test-first in small
steps, each verified by tests and a real run before it is committed in small commits.

**System design.** See [ARCHITECTURE.md](ARCHITECTURE.md) and [DATABASE.md](DATABASE.md).

**Modules.** `config` (binding and startup checks), `model` (catalog and resolution), `provider` (types and
settings, three adapters, registry), `chat` (the chat endpoint), `web` (error handling), `usage` (ledger and budgets), `api` (controllers).

**Implementation highlights.**
- Configuration is the model registry and is validated at startup, so a typo fails fast instead of at the first call.
- A missing database password stops startup with a plain message instead of a misleading auth error.
- The budget sum is served by an index-only scan (`(model_id, created_at) INCLUDE (total_tokens)`).
- A single injected `Clock` lets tests freeze time at 2026-12-31 22:30 UTC to cover day, month and year rollover.

**Results (2026-12-08).** 147 tests pass (`./mvnw clean verify`), 96% instruction coverage. Every planned feature works. `/chat/stream` streamed a
93-second answer live under a 5 s idle timeout, and a mid-stream hang-up was recorded as `ABORTED` within 8 s. `POST /api/v1/chat` returned
a real reply from local Ollama (`qwen3.5:4b`, 508 tokens, one ledger row), and a 50-token cap returned a live 429
with the right `Retry-After`. Anthropic and Gemini are tested only against WireMock. Earlier (2026-12-06), a real run on the local
`llm_connector` database: Flyway created `connector.token_usage`, and `GET /api/v1/models` returned all 4 models with
correct budgets (only `local-qwen` available, since no keys were set).

**Challenges.** See the log below (misleading DB error, key leak via record `toString`, Boot 4 package moves).

**Future scope.** Live tests against the real Anthropic and Gemini APIs, then possibly fallback chains, cost
estimates per model, a configurable budget time zone, and a reservation scheme for hard caps.

**References.** Provider API docs (Anthropic Messages API, Google Gemini API, OpenAI Chat Completions), Spring Boot
4.2 reference, PostgreSQL 18 docs, RFC 9457 (Problem Details).

## Part 2: Log (newest first)

### 2026-12-08: Gemini adapter checked live
- **What:** with a free AI Studio key in `.env`, the shipped `gemini-flash` model (`gemini-3.5-flash`) was called
  through the running jar. Four calls, all `200`: `/chat` with a system message (5 s), `/chat/stream` (10 s: one
  `:keep-alive` while the model was thinking, three `delta` events, then `done` with usage), a multi-turn
  conversation chosen with `?model=` (answered "42" from the earlier turn, so `assistant` → `model` role mapping
  works), and `maxTokens: 30` (empty `content`, `finishReason: "length"`, mapped from Gemini's `MAX_TOKENS`).
- **Checked:** four `COMPLETED` ledger rows totalling 903 tokens, matching `used` in `GET /api/v1/models`; the key
  appears 0 times in the app log; no warnings.
- **Seen:** completion tokens include Gemini's thinking (288 for a one-sentence answer), as designed
  (`totalTokenCount − promptTokenCount`).
- **Doc fix:** the real stream writes `data: {...}` (with a space); the README example showed `data:{...}`. Both are
  valid SSE; the example now matches the real output.
- **Still open:** Anthropic is tested only against WireMock (needs a paid key). Free tiers mostly limit requests per
  day (Gemini 3.5 Flash: 20, as copied from the AI Studio rate-limit page on 2026-12-07, not re-checked), which the connector's token budgets do not cover.

### 2026-12-08: README setup gaps closed
- **Why:** a read-through as a new cloner found steps that would fail on the first try.
- **Fixed:** `mvnw` is now committed as executable (it was `100644`, so `./mvnw` gave "Permission denied" on macOS
  and Linux); requirements table with install links (Temurin 21, PostgreSQL, Ollama, Git) and a clone step; new
  "Send your first prompt" step; test command is `./mvnw clean verify`; new jar build-and-run step; five
  troubleshooting rows.
- **Checked live before documenting:** `./mvnw clean package -DskipTests` then `java -jar` from the project folder
  (reads `.env`, health UP, `/chat` answered from Ollama). In Windows PowerShell 5.1, `curl` is an alias for
  `Invoke-WebRequest` (error "A parameter cannot be found that matches parameter name 'X'"), and `curl.exe` with
  inline JSON gets `400 Failed to read request` because PowerShell breaks the quotes; `Invoke-RestMethod` with a
  `$body` string works, so the README shows that form.
- **Lesson:** `qwen3.5:4b` used 3,538 completion tokens (hidden thinking) for a five-word reply, and with
  `maxTokens: 800` it returned empty `content` with `finishReason: "length"`. The README now warns about this.

### 2026-12-08: MIT license
- **Decision (owner):** MIT, so teams can clone and use the template in their own services, commercial ones
  included, with only the copyright notice to keep. Apache-2.0 was the alternative (adds a patent grant); MIT was
  chosen as the simplest. `LICENSE` added, `pom.xml` names it, README updated.

### 2026-12-08: Step 6 done (optional caller keys); all planned features built
- **Built:** `ApiKeyFilter` on `/api/*` when `CONNECTOR_API_KEYS` is set: SHA-256 of both sides, `MessageDigest.isEqual`
  against every key with no early exit, `401` problem with `WWW-Authenticate: ApiKey header="X-API-Key"`, key never
  logged or echoed, health left open, startup log line saying whether the check is on.
- **Review findings:** added `WWW-Authenticate` (RFC 9110 requires it on 401); trimmed the presented key like the
  configured ones; added full-app tests for a wrong key and for `/chat/stream`. **Declined:** letting CORS preflights
  through (there is no CORS support, and browser-held keys are not secret, so the README says server-to-server only);
  adding `type`/`instance` to the 401 body (the other problem responses do not carry them either, so shapes already
  match); lowering rejection logs to DEBUG (failed credentials are worth seeing; the default bind is `127.0.0.1`).
- **Verified live:** with a generated key, `/api/v1/models` and `/api/v1/chat` without or with a wrong key → 401,
  right key → 200, `/actuator/health` → 200 without a key; the key appeared 0 times in the log.
- **Lesson:** `./mvnw verify` keeps old surefire reports, so counts summed from them can include deleted tests; use
  `clean verify` for numbers that go into docs (a stale report inflated three earlier counts by one).

### 2026-12-08: Step 5 done (`POST /api/v1/chat/stream`)
- **Finding (experiment before coding):** Spring's `JdkClientHttpRequestFactory` read timeout limits the whole body,
  not silence: a steady Ollama stream was cut ~8 s after its headers with an 8 s timeout. Kept for `/chat` (a total
  limit makes sense there); streams use a second client with no read timeout plus our own idle watchdog.
- **Incident:** closing the response did not wake a read blocked in the JDK client; the stream only ended when the
  server hung up. **Fix:** the watchdog also interrupts the reading thread and clears the interrupt afterwards.
- **Incident:** WireMock's chunked dribble sent no bytes until the end, so it could not test stream timing. **Fix:**
  stream timing tests use a real JDK `HttpServer`.
- **Live finding:** a caller who hung up while the model was thinking was only noticed ~28 s later (first text),
  while Ollama kept generating. **Fix:** `:keep-alive` comments at most every 5 s on provider activity; re-tested:
  noticed in 7-8 s.
- **Review findings fixed:** no timeout before response headers; the 30-minute stream limit ended without an `error`
  event; unexpected exceptions skipped the `ABORTED` row; writing to a slow caller counted as provider silence (and
  could be interrupted); a race could fire a stale timeout (now a generation counter); SSE comment lines (e.g.
  OpenRouter's `: OPENROUTER PROCESSING`) did not reset the idle timer.
- **Decision:** a stream that fails after the provider sent data is recorded as `ABORTED` with the usage so far; one
  that fails before any data records nothing (same rule as `/chat`).
- **Verified live (Ollama):** 93 s stream under a 5 s idle timeout (371 deltas, usage 29 + 3,267), keep-alives during
  thinking, hang-up recorded as `ABORTED`, 404 before the stream. Not verified live: Anthropic and Gemini streaming.

### 2026-12-08: Step 4 done (`POST /api/v1/chat`)
- **Built:** three adapters, `ProviderRegistry`, `ChatService`, `ChatController`, `ApiExceptionHandler`,
  `BudgetService.checkAvailable`. The planned `UsageRecorder` class was not needed: `ChatService` writes the row.
- **Incident:** every WireMock call failed with `RST_STREAM`. **Cause:** the JDK `HttpClient` tries an h2c upgrade on
  plain `http://`, and some servers reset it. **Fix:** pin the provider client to HTTP/1.1. Real self-hosted
  OpenAI-compatible servers could do the same.
- **Incident:** the first adapter test in a fresh JVM timed out at 500 ms (warm-up). **Fix:** 5 s read timeout in
  normal adapter tests; only timeout tests use a short one.
- **Review findings fixed:** (1) OpenAI reasoning models reject `max_tokens`; a live test showed Ollama *ignores*
  `max_completion_tokens` (661 tokens against a cap of 20), so a global switch would have removed Ollama's cap.
  Added per-provider `max-tokens-param` (default `max_tokens`). (2) A ledger write failure after a paid reply gave
  a 500 and lost the reply; now it is logged and the reply returned. (3) Gemini-blocked prompts were billed but never
  counted; now they return `finishReason: "blocked"` and are recorded. (4) Controller tests now empty the ledger
  first. A reported 502-instead-of-504 on a stalled body did not reproduce; a test now guards it.
- **Lesson:** an env var such as `LLM_MODELS_0_DAILYTOKENBUDGET` replaces the whole `llm.models` list, not one
  field. Startup validation caught it; documented in the README.
- **Decision:** failed provider calls are not recorded (no usage is reported for them); documented as a limit.
- **Verified live:** Ollama reply and ledger row, 404, 409, 400, and a 429 with `Retry-After` 18486 s (time to UTC
  midnight). Not verified live: Anthropic and Gemini (no keys).

### 2026-12-06: Step 3 done and pushed (ledger + `/models`)
- **Decision:** `token_usage` uses a bigint identity key, a unique `request_id` (a call can never be counted twice),
  CHECK constraints (no negative counts, `total = prompt + completion`, known status) and one covering index for the
  budget sum. Budgets use UTC day/month windows; `remaining` never goes below 0.
- **Decision:** `JdbcClient` instead of JPA: one append-only table does not need an ORM.
- **Lesson:** a controller test with a full context costs ~20 s once; later tests reuse the cached context.
- Pushed as 4 commits (main `b81d4eb`).

### 2026-12-06: Step 2 done (config + catalog)
- **Incident (caught in review):** `LlmProperties.Provider` is a record, so its generated `toString()` printed the
  API key; any log of the config would leak it. **Fix:** override `toString()` without the key, test-first.
- **Incident:** with no `DB_PASSWORD`, Spring used the literal placeholder and the error was "password
  authentication failed", which sends people looking in the wrong place (the README even claimed a different error).
  **Fix:** `DatabasePasswordCheck` stops startup with a clear message; README corrected after a real run.
- **Lesson:** Spring Boot 4 moved classes: `EnvironmentPostProcessor` is now `org.springframework.boot`, `@JdbcTest`
  and `AutoConfigureMockMvc` are in new `*.test.autoconfigure` packages. Check before assuming Boot 3 names.
- **Process slip:** four config classes were written before their tests. Tests were added afterwards and checked by
  breaking the code on purpose; strict test-first since then.
- **Decision:** package `dev.vaibhavjain.llmconnector` (from the owner's domain), replacing a name picked without
  asking.

### 2026-12-06: Step 1 done (skeleton + local PostgreSQL)
- **Decision:** no Docker at all (owner's call): the app and tests use local PostgreSQL 18, databases
  `llm_connector` and `llm_connector_test`, schema `connector`, login `llm_connector_app` with rights only in that
  schema. Testcontainers removed.

### 2026-12-05: Design agreed
- **Java 21 + Spring Boot** over Flask/FastAPI: mature stack, matches the owner's Java backend focus.
- **Own token ledger** over provider balances: OpenAI, Anthropic and Gemini have no remaining-tokens API.
- **Hand-rolled adapters** over Spring AI or provider SDKs: three small protocols, full control of usage, errors
  and streaming, fewer dependencies for people who clone it.
- **Separate `/chat/stream`** instead of a `stream` flag; default `maxTokens` 4096; optional `X-API-Key` auth, off
  by default, with the `127.0.0.1` bind as the safety net.
- **Provider facts checked:** Anthropic rejects `temperature`/`top_p`/`top_k` on API version 2026-10-21; Gemini's
  key goes in the `x-goog-api-key` header; Gemini usage is counted from `totalTokenCount` so thinking tokens count.
