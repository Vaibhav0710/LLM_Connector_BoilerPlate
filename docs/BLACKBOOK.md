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
settings; adapters planned), `usage` (ledger and budgets), `api` (controllers).

**Implementation highlights.**
- Configuration is the model registry and is validated at startup, so a typo fails fast instead of at the first call.
- A missing database password stops startup with a plain message instead of a misleading auth error.
- The budget sum is served by an index-only scan (`(model_id, created_at) INCLUDE (total_tokens)`).
- A single injected `Clock` lets tests freeze time at 2026-12-31 22:30 UTC to cover day, month and year rollover.

**Results (2026-12-06).** 45 tests pass (`./mvnw verify`), 98% instruction coverage. Real run on the local
`llm_connector` database: Flyway created `connector.token_usage`, and `GET /api/v1/models` returned all 4 models with
correct budgets (only `local-qwen` available, since no keys were set).

**Challenges.** See the log below (misleading DB error, key leak via record `toString`, Boot 4 package moves).

**Future scope.** `/chat` and `/chat/stream`, optional caller API keys, then possibly fallback chains, cost
estimates per model, a configurable budget time zone, and a reservation scheme for hard caps.

**References.** Provider API docs (Anthropic Messages API, Google Gemini API, OpenAI Chat Completions), Spring Boot
4.2 reference, PostgreSQL 18 docs, RFC 9457 (Problem Details).

## Part 2: Log (newest first)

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
