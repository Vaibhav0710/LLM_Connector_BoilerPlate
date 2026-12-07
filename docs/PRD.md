# Product requirements: LLM Connector

Last updated 2026-12-08.

## Problem

A backend team that wants to use LLMs ends up writing the same code in every service: one HTTP client per provider,
each with its own request format, streaming format and error shape. Most providers (OpenAI, Anthropic, Gemini) also
have **no API that says how many tokens you have left**, so nobody notices a runaway bill until the invoice arrives.

## Who it is for

- **Backend developers** who clone this repository as a starting point and run it next to their own services.
- **Their services**, which call it over HTTP instead of calling LLM providers directly.

It is a template to fork and own, not a hosted product or a library.

## Goals

1. One small HTTP API in front of many LLM providers.
2. Token budgets per model (daily and/or monthly) that the connector enforces itself.
3. Adding a provider that speaks a supported protocol takes configuration only, no code.
4. Easy to clone and run: Java 21, local PostgreSQL, one `.env` file.
5. Safe by default: keys stay in env vars, never in responses or logs; binds to `127.0.0.1`.

## Non-goals

- Billing in money. Budgets count tokens, not currency.
- Built-in user accounts or caller authorization (only an optional shared API-key check is included).
- Fallback chains (try model B when model A fails), caching, prompt templates, tool calling, images, embeddings.
- Exact provider-side balances: "tokens left" is the connector's own ledger, not the provider's numbers.

## Use cases

- **U1.** A service lists the models it can use and sees, for each, whether it is usable and how many tokens are left
  today and this month.
- **U2.** A service sends a conversation to a named model (or the default) and gets the reply plus token usage.
- **U3.** A service streams a reply token by token for a chat UI.
- **U4.** An operator caps an expensive model at N tokens a day; once spent, calls get a clear `429` with the reset
  time instead of silently spending money.
- **U5.** A developer adds a new OpenAI-compatible provider (e.g. OpenRouter) by adding a few lines of YAML and an
  env var.

## Functional requirements

| # | Requirement | Status |
|---|---|---|
| F1 | Providers and models are defined in `application.yml` under `llm.*`; keys come only from env vars | Done |
| F2 | Startup fails with a clear message on broken config: unknown provider, duplicate model id, unknown default model, missing base URL, budget ≤ 0, unknown provider type | Done |
| F3 | Startup fails with a clear message when no database password is configured | Done |
| F4 | A provider without a key makes its models `available: false`; it is not a startup error | Done |
| F5 | `GET /api/v1/models` returns every model in config order with provider, provider model id, availability and daily/monthly budget windows (`limit`, `used`, `remaining`, `resetsAt`; `null` when no cap) | Done |
| F6 | Every LLM call is recorded once in the `token_usage` ledger (unique request id) | Done (streams record `ABORTED` with the usage so far when cut short) |
| F7 | `POST /api/v1/chat`: model chosen from body `model`, else `?model=`, else `llm.default-model`; returns reply, finish reason and usage | Done |
| F8 | Errors are RFC 9457 `ProblemDetail`: 400 validation, 404 unknown model, 409 no key, 429 budget spent (with `Retry-After`), 502 provider error, 504 provider timeout | Done |
| F9 | `maxTokens` defaults to `llm.default-max-tokens` (4096) | Done |
| F10 | Three adapters: OpenAI-compatible, Anthropic, Gemini | Done (only OpenAI-compatible checked live, against Ollama; Anthropic and Gemini against WireMock) |
| F11 | `POST /api/v1/chat/stream`: SSE `delta` events, then `done` with usage, or `error`; aborted and usage-less streams are still recorded | Done |
| F12 | Optional caller auth: if `CONNECTOR_API_KEYS` is set, every `/api/**` request needs a matching `X-API-Key` (constant-time compare), else `401` | Done |

## Non-functional requirements

- **Security:** keys never appear in responses, logs or `toString()`; prompt text is never logged; raw provider error
  bodies are not passed to callers. See [SECURITY.md](SECURITY.md).
- **Reliability:** connect timeout 10 s, read timeout 120 s (configurable); the budget check runs before each call.
- **Performance:** virtual threads, so one blocking provider call per request is fine. The budget sum is served by
  an index-only scan.
- **Portability:** no Docker required; only tested on PostgreSQL 18; the schema needs 11 or newer (`INCLUDE` indexes).
- **Quality:** test-first; ≥ 80% coverage on new code (currently 96% instruction coverage).

## Success measures

- A developer can go from `git clone` to a working `/models` call in under 15 minutes with the README alone.
- A real chat call against a free model (local Ollama) returns a reply and writes exactly one ledger row.
- A model with a 50-token daily cap refuses the second call with `429`, and `/models` shows `remaining: 0`.
- No key ever shows up in any response or log line (checked by tests).

## Scope and phases

| Step | What | Status |
|---|---|---|
| 1 | Project skeleton, local PostgreSQL, Flyway, health check | Done 2026-12-06 |
| 2 | Config binding, model catalog, startup checks | Done 2026-12-06 |
| 3 | Usage ledger, budget windows, `GET /api/v1/models` | Done 2026-12-06 |
| 4 | `POST /api/v1/chat`, three adapters, error mapping, 429 | Done 2026-12-08 |
| 5 | `POST /api/v1/chat/stream` (SSE) | Done 2026-12-08 |
| 6 | Optional `X-API-Key` filter, live checks, code review, final docs | Done 2026-12-08 |

## Open questions

- **License:** MIT or Apache-2.0? Not chosen yet; until then the code is not licensed for reuse.
- **Budget time zone:** windows are UTC (the daily reset is 05:30 IST). Keep UTC or make the zone configurable?
- **Concurrent overshoot:** the check-then-call design lets parallel calls overshoot a cap. Accepted and documented
  for now; a reservation scheme could come later if anyone needs a hard cap.
