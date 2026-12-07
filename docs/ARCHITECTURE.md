# Architecture

Last updated 2026-12-08. Everything in the agreed design is built.

## Overview

```
                      ┌──────────────────────── LLM Connector (Spring Boot, 127.0.0.1:8080) ────────────────────────┐
your service ──HTTP──►│ api/ModelsController ──► model/ModelCatalog ──► usage/BudgetService ──► usage/UsageRepository │──► PostgreSQL
                      │ chat/ChatController ──► chat/ChatService ──► provider/ProviderRegistry ──► three adapters       │      (token_usage)
                      └──────────────────────────────────────────────────────────────────────────────┬───────────────┘
                                                                                                     ▼
                                                                    Ollama / Groq / OpenAI-compatible, Anthropic, Gemini
Optional: ApiKeyFilter in front of /api/* when CONNECTOR_API_KEYS is set.
```

## Components

| Package | Class | Owns |
|---|---|---|
| `config` | `LlmProperties` | Binds and validates `llm.*` (providers, models, defaults, HTTP timeouts). `Provider.toString()` hides the key |
| | `LlmConfiguration` | Enables `LlmProperties` |
| | `DatabasePasswordCheck` | `EnvironmentPostProcessor` (registered in `META-INF/spring.factories`): stops startup with a clear message when `spring.datasource.password` is empty |
| | `ClockConfiguration` | The app's single `Clock` (UTC), so tests can freeze time |
| `provider` | `ProviderType` | The three wire protocols: `OPENAI_COMPATIBLE`, `ANTHROPIC`, `GEMINI` |
| | `ProviderSettings` | One provider at runtime: name, type, base URL, key, whether a key is required; `isAvailable()` |
| `model` | `ModelCatalog` | All models in config order; startup checks; `resolve(body, query)` → body, else query, else default |
| | `ModelDefinition` | One model: id, provider, provider model id, optional daily/monthly budget |
| | `UnknownModelException`, `InvalidLlmConfigException` | Unknown id at request time (→ 404); broken config at startup |
| `usage` | `UsageRepository` | `token_usage` reads/writes over `JdbcClient` (insert, sum since an instant) |
| | `BudgetService` | Daily and monthly windows per model: limit, used, remaining (never below 0), reset time |
| | `TokenUsage`, `UsageStatus`, `BudgetWindow`, `ModelBudget` | Records for a ledger row and the budget view |
| `api` | `ModelsController`, `ModelResponse` | `GET /api/v1/models` |
| `config` | `ProviderHttpConfiguration` | The one `RestClient` all adapters share: JDK HTTP client pinned to HTTP/1.1 (plain-http h2c upgrades get reset by some servers), timeouts from `llm.http` |
| `chat` | `ChatController`, `ChatService`, `ChatRequest`, `ChatResponse`, `PreparedChat` | `POST /api/v1/chat` and `/chat/stream`: resolve, check key and budget (`prepare`), call the adapter, record usage. A failed ledger write is logged and the reply still returned |
| | `ChatStreamTask`, `StreamEvents`, `ClientDisconnectedException` | Runs one stream on a worker thread: `delta` / `done` / `error` events, keep-alives, disconnect detection, the 30-minute limit |
| `provider` | `ProviderAdapter`, `OpenAiCompatibleAdapter`, `AnthropicAdapter`, `GeminiAdapter`, `ProviderRegistry` | One adapter per protocol; the registry picks by `ProviderType` and fails at startup unless each type has exactly one adapter |
| | `ProviderCalls`, `FinishReasons`, `Conversations` | Shared helpers: map HTTP failures to `ProviderException` (502) / `ProviderTimeoutException` (504) without provider bodies; normalise finish reasons; split system text from the conversation |
| | `ProviderStreams`, `SseParser`, `StreamProgress`, `StreamListener`, `ProviderJson` | Read provider SSE with an idle (not total) timeout; collect text, usage and finish reason as they arrive; parse events without passing on their text on failure |
| | `ChatMessage`, `ChatRole`, `ChatCommand`, `ChatResult`, `TokenCounts`, `MaxTokensParam` | Protocol-neutral request and result types; `MaxTokensParam` picks `max_tokens` or `max_completion_tokens` per OpenAI-compatible provider |
| `usage` | `BudgetService.checkAvailable`, `BudgetExceededException` | Refuse with 429 when a cap is spent (monthly checked first, so `Retry-After` is the later reset) |
| `web` | `ApiExceptionHandler` | RFC 9457 `ProblemDetail` for every error; validation errors list `field: message` lines |
| `web` | `ApiKeyFilter`, `ApiKeyFilterConfiguration` | Optional caller check on `/api/*` (`X-API-Key`, SHA-256 + constant-time compare, 401 with `WWW-Authenticate`) |
| `config` | `CallerAuthProperties` | `connector.auth.api-keys` from `CONNECTOR_API_KEYS`; `toString` shows only the count |

## Data flow

**`GET /api/v1/models` (built).** `ModelsController` takes `ModelCatalog.all()` and, for each model, asks
`BudgetService.budgetOf(model)`. For each cap that is set, the service sums `total_tokens` since the start of the
current UTC day or month and returns `{limit, used, remaining, resetsAt}`. A missing cap is `null` and costs no query.
Four models with both caps set cost at most 8 small index-only queries.

**`POST /api/v1/chat` (built).** `ChatController` validates the body (400) → `ChatService` → `ModelCatalog.resolve`
(404) → provider has no key (409) → `BudgetService.checkAvailable` (429 + `Retry-After` = seconds to `resetsAt`) →
`ProviderRegistry` → adapter calls the provider (502 on error, 504 on timeout) → `ChatService` writes one
`token_usage` row with the provider's own counts (`USAGE_UNKNOWN` with 0 tokens if it sent none) → reply. A failed
provider call records nothing.

**`POST /api/v1/chat/stream` (built).** `ChatController` runs the same checks through `ChatService.prepare`, so every
refusal is a normal HTTP error. It then returns an `SseEmitter` and hands a `ChatStreamTask` to the application task
executor (virtual threads). The task calls `ChatService.stream`, which calls the adapter's `stream` with a
`StreamProgress`. `ProviderStreams` sends the request on a client with no total timeout and reads the provider's
SSE: an `IdleWatch` ends the call (interrupt + close) when the provider sends nothing, not even a comment line, for
`read-timeout`, from the moment the request is sent; it is paused while we write to our own caller. Each piece of text
becomes a `delta` event; any provider activity without text sends a `:keep-alive` comment at most every 5 s. The task
ends with `done` or `error`. Ledger: `COMPLETED` / `USAGE_UNKNOWN` at the end; `ABORTED` with the usage so far if the
caller left or anything failed after the provider sent data; nothing if it failed before.

## Tech stack

| Part | Choice |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 4.2.0 (`spring-boot-starter-webmvc`, `-jdbc`, `-flyway`, `-validation`, `-actuator`), Jackson 3, virtual threads |
| Database | PostgreSQL 18 (local service), Flyway migrations, `JdbcClient` (no JPA) |
| HTTP to providers | Spring `RestClient` on the JDK `HttpClient` (`spring-boot-starter-restclient`), HTTP/1.1; two clients: whole replies (total read timeout) and streams (idle timeout only) |
| Build | Maven wrapper; JaCoCo 0.8.13 |
| Tests | JUnit 5, AssertJ, Mockito, `MockMvcTester`, `ApplicationContextRunner`, WireMock 3.13.2 (for adapters) |

## Folder structure

```
src/main/java/dev/vaibhavjain/llmconnector/
  LlmConnectorApplication.java
  api/        HTTP controllers and response records
  config/     configuration properties, startup checks, Clock
  model/      model catalog and model resolution
  chat/       POST /api/v1/chat
  provider/   provider settings, the three adapters, registry
  web/        error handling
  usage/      token ledger and budgets
src/main/resources/
  application.yml                 app, datasource, llm.* config
  db/migration/V1__create_token_usage.sql
  META-INF/spring.factories       registers DatabasePasswordCheck
src/test/...                      same packages; application-test.yml points at llm_connector_test
docs/                             these documents
```

## External services

| Service | Protocol | Key env var | Notes |
|---|---|---|---|
| Ollama (local) | OpenAI-compatible | none | Default model `local-qwen` → `qwen3.5:4b` |
| Groq | OpenAI-compatible | `GROQ_API_KEY` | `openai/gpt-oss-20b` |
| Google Gemini | Gemini | `GEMINI_API_KEY` | `gemini-3.5-flash`; key in `x-goog-api-key` header, never `?key=` |
| Anthropic | Anthropic | `ANTHROPIC_API_KEY` | `claude-opus-5-5`; `anthropic-version: 2026-10-21`; must not send `temperature`/`top_p`/`top_k` |

## Key decisions

| Decision | Why | Rejected |
|---|---|---|
| Java 21 + Spring Boot | Mature HTTP/validation/DB stack; fits the owner's Java backend profile | Flask, FastAPI |
| Own token ledger in Postgres | Most providers have no "tokens left" API | Reading provider balances |
| Hand-rolled adapters over `RestClient` | Three small protocols; full control of errors, usage and streaming; no heavy dependency | Spring AI, provider SDKs |
| Config is the model registry | Adding a provider is YAML + env var | Models in a DB table |
| Budgets in config, usage in DB | Budgets are policy and change with deploys; usage is data | Budgets in DB |
| UTC budget windows | One unambiguous reset time for everyone | Server-local time |
| `JdbcClient`, no JPA | One append-only table and one sum query | Spring Data JPA |
| Separate `/chat/stream` endpoint | Different content type and error model from JSON `/chat` | A `stream` flag on `/chat` |
| No Docker | Owner's choice; local PostgreSQL for app and tests | Docker Compose, Testcontainers |
| Optional `X-API-Key`, off by default | Every team has its own auth; still a safe default via `127.0.0.1` bind | Built-in user auth |

More detail and dates in [BLACKBOOK.md](BLACKBOOK.md).

## Known limits

- The budget check runs before the call, so concurrent calls can overshoot a cap by up to one call each.
- Budgets count tokens, not money; prices differ per model.
- Failed provider calls are not recorded, though a provider may bill part of one.
- `temperature` is dropped for Anthropic (rejected on API version 2026-10-21) and ignored by recent Gemini models.
- Aborted streams are recorded with the usage known so far (often 0); streams without usage as `USAGE_UNKNOWN`.
- Budget windows are UTC; in India the daily reset is 05:30 IST.
- The ledger only counts calls made through this connector, not other use of the same key.
