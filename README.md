# LLM Connector

A starter service that connects your backend to LLM providers through one small, consistent API. Clone it, add your
API keys, and every service you own can list the available models, see how many tokens each one has left, and send
prompts. No service has to know each provider's API.

> **Status: under construction.** Postgres, startup and the health check work today (see
> [Getting started](#getting-started)). The `/api/v1/*` endpoints below are the agreed design and are being built
> test-first; they don't work yet. This README is updated as each part lands.

## Why

Every provider has its own request format, streaming format and error shape, and most of them (OpenAI, Anthropic,
Gemini) have **no API that tells you how many tokens you have left**. This connector solves both:

- **One API for many providers.** OpenAI-compatible APIs (OpenAI, Groq, OpenRouter, Ollama and others), Anthropic and
  Google Gemini sit behind the same two endpoints.
- **Token budgets you control.** Each model can have a daily and/or monthly token budget. The connector records the
  usage of every call in Postgres and reports what is used and what is left. When a budget runs out, it refuses the
  call with a clear `429` instead of letting the bill grow.

## API (planned)

### `GET /api/v1/models`

Lists every configured model, whether it can be used (its provider has a key), and its budget.

```json
[
  {
    "id": "groq-gpt-oss-20b",
    "provider": "groq",
    "providerModel": "openai/gpt-oss-20b",
    "available": true,
    "budget": {
      "daily":   { "limit": 100000, "used": 12450, "remaining": 87550, "resetsAt": "2026-12-06T00:00:00Z" },
      "monthly": null
    }
  }
]
```

`null` means that window has no cap. Days and months are counted in UTC.

### `POST /api/v1/chat`

Sends messages to a model and returns the full reply.

```json
{
  "model": "groq-gpt-oss-20b",
  "messages": [
    { "role": "system", "content": "You are a helpful assistant." },
    { "role": "user", "content": "Explain idempotency in one paragraph." }
  ],
  "maxTokens": 500,
  "temperature": 0.7
}
```

The model is chosen in this order: the `model` field in the body, then a `?model=` query parameter, then the
configured default. `maxTokens` and `temperature` are optional.

```json
{
  "requestId": "6f1c0e5a-2b7d-4c1e-9a43-0d8f6b2e7c11",
  "model": "groq-gpt-oss-20b",
  "content": "Idempotency means ...",
  "finishReason": "stop",
  "usage": { "promptTokens": 31, "completionTokens": 118, "totalTokens": 149 }
}
```

### `POST /api/v1/chat/stream`

Same request body. The reply streams back as Server-Sent Events: one `delta` event per piece of text, then a `done`
event carrying the usage, or an `error` event if the provider fails part-way.

```
event: delta
data: {"text":"Idempotency means"}

event: done
data: {"requestId":"...","model":"groq-gpt-oss-20b","finishReason":"stop","usage":{"promptTokens":31,"completionTokens":118,"totalTokens":149}}
```

### Errors

Errors use the standard [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem format
(`application/problem+json`). Provider error bodies and keys are never passed through.

| Status | When |
|---|---|
| 400 | The request body is invalid |
| 401 | Caller API keys are switched on and the `X-API-Key` header is missing or wrong |
| 404 | Unknown model id |
| 409 | The model's provider has no API key configured |
| 429 | The model's daily or monthly token budget is used up (`Retry-After` says when it resets) |
| 502 | The provider returned an error or could not be reached |
| 504 | The provider did not answer in time |

## Configuration (planned)

Providers and models live in `application.yml`; keys come only from environment variables.

```yaml
llm:
  default-model: local-qwen
  default-max-tokens: 4096
  providers:
    ollama:
      type: openai-compatible
      base-url: http://localhost:11434/v1
      api-key-required: false
    groq:
      type: openai-compatible
      base-url: https://api.groq.com/openai/v1
      api-key: ${GROQ_API_KEY:}
    anthropic:
      type: anthropic
      base-url: https://api.anthropic.com
      api-key: ${ANTHROPIC_API_KEY:}
    gemini:
      type: gemini
      base-url: https://generativelanguage.googleapis.com
      api-key: ${GEMINI_API_KEY:}
  models:
    - id: local-qwen
      provider: ollama
      provider-model: qwen3.5:4b
    - id: groq-gpt-oss-20b
      provider: groq
      provider-model: openai/gpt-oss-20b
      daily-token-budget: 100000
    - id: gemini-flash
      provider: gemini
      provider-model: gemini-3.5-flash
      daily-token-budget: 100000
      monthly-token-budget: 2000000
    - id: claude-opus
      provider: anthropic
      provider-model: claude-opus-5-5
      monthly-token-budget: 1000000
```

A provider without a key does not stop the service; its models simply show `available: false`. A mistake in the
config, such as a model pointing at a provider that doesn't exist, stops the service at startup with a clear
message.

**Adding a provider** that speaks one of the three supported protocols (`openai-compatible`, `anthropic`, `gemini`)
needs config only. A provider with a new protocol needs one adapter class.

## Security

**By default this service has no authentication**, because every team protects its services differently. Two
safeguards come built in:

- It listens on `127.0.0.1` only, so other machines cannot reach it unless you change `SERVER_ADDRESS`.
- Optional caller keys: set `CONNECTOR_API_KEYS` (comma-separated) and every `/api/**` request must send one of
  them in the `X-API-Key` header.

**Do not expose this service to the internet without authentication.** Anyone who can reach it can spend your
provider budgets. Replace or extend the key check with your own auth (OAuth2, mTLS, a gateway) as needed.

Prompt text is never logged.

## Known limits

- **Budgets count tokens, not money.** Prices differ per model; set budgets with that in mind.
- **Budgets can overshoot slightly.** The budget is checked before a call, so calls running at the same time can
  each pass the check and go over the cap by up to one call each.
- **Stopped streams may be undercounted.** Providers report usage at the end of a stream. If the caller
  disconnects early, the call is recorded as `ABORTED` with whatever usage was known, often zero.
- **Provider differences.** Anthropic no longer accepts `temperature` on its current API version, so it is not
  sent there; recent Gemini models ignore it.
- **Not in v1:** fallback to another model when one fails or is over budget, cost tracking in money, and tool or
  function calling.

## Tech stack

Java 21 · Spring Boot 4.2 · PostgreSQL + Flyway · JUnit 5, Testcontainers, WireMock · Maven

## Getting started

### 1. Requirements

- **Java 21** (`java -version`)
- **Docker** (Docker Desktop on Windows/macOS), for Postgres and for the tests
- Maven is not needed; the project ships the Maven wrapper (`./mvnw`, or `mvnw.cmd` on Windows)

### 2. Create your `.env`

```bash
cp .env.example .env          # Windows PowerShell: Copy-Item .env.example .env
```

Open `.env` and set at least `DB_PASSWORD`. Docker Compose and the app both read this file. It is git-ignored;
never commit it.

### 3. Start Postgres

```bash
docker compose up -d --wait   # starts postgres:18 on 127.0.0.1:5433 and waits until it is healthy
docker compose ps             # should show "(healthy)"
```

The container uses port **5433** so it doesn't clash with a Postgres already installed on 5432. Change `DB_PORT` in
`.env` to use another port. Useful commands:

```bash
docker compose logs -f postgres                                       # follow the database log
docker compose exec postgres psql -U llm_connector -d llm_connector   # open a SQL shell
docker compose stop                                                   # stop, keep the data
docker compose down -v                                                # remove the container AND its data
```

**Using your own Postgres instead:** create an empty database and a user, then point `DB_HOST`, `DB_PORT`,
`DB_NAME`, `DB_USERNAME` and `DB_PASSWORD` in `.env` at it. The app creates its tables itself through Flyway on
startup.

```sql
CREATE USER llm_connector WITH PASSWORD 'your-password';
CREATE DATABASE llm_connector OWNER llm_connector;
```

### 4. Run the app

```bash
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

Check it is up (the database check is part of this):

```bash
curl http://127.0.0.1:8080/actuator/health
# {"groups":["liveness","readiness"],"status":"UP"}
```

Stop it with `Ctrl+C`. The app listens on `127.0.0.1:8080` by default; change `SERVER_ADDRESS` / `SERVER_PORT` in
`.env`.

### 5. Run the tests

```bash
./mvnw verify                          # all tests + coverage report in target/site/jacoco/index.html
./mvnw test -Dtest=SomeTestClass       # one test class
```

The tests start their own throwaway Postgres container, so Docker must be running, but the database from step 3 is
not needed.

## Getting API keys

You only need keys for the providers you use. A provider without a key doesn't break anything: its models show
`available: false`. Put each key in `.env`, then restart the app.

| Provider | Where to create the key | `.env` variable | Notes |
|---|---|---|---|
| **Ollama** (local) | No key needed | none | Install from [ollama.com](https://ollama.com), then `ollama pull qwen3.5:4b`. Runs on your machine at `http://localhost:11434`; best for trying the connector for free. |
| **Groq** | [console.groq.com/keys](https://console.groq.com/keys) | `GROQ_API_KEY` | Has a free tier with rate limits. Model list: [console.groq.com/docs/models](https://console.groq.com/docs/models). |
| **Google Gemini** | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) | `GEMINI_API_KEY` | Sign in with a Google account. Has a free tier with rate limits. |
| **Anthropic (Claude)** | [platform.claude.com/keys/api-keys](https://platform.claude.com/keys/api-keys) ([guide](https://platform.claude.com/docs/en/get-api-key)) | `ANTHROPIC_API_KEY` | Paid; needs credits on the account. |
| **OpenRouter** | [openrouter.ai/keys](https://openrouter.ai/keys) | add your own, e.g. `OPENROUTER_API_KEY` | OpenAI-compatible: add it as an `openai-compatible` provider with base URL `https://openrouter.ai/api/v1`. |

Steps for each provider:

1. Sign in (or sign up) on the provider's page in the table.
2. Create a new API key and copy it at once; most providers show it only one time.
3. Paste it into `.env`, for example `GROQ_API_KEY=gsk_...`, with no quotes and no spaces.
4. Restart the app. The provider's models now show `available: true` in `GET /api/v1/models`.

Free-tier limits change often, so check them on the provider's site. The connector's own token budgets are separate:
they protect you even when the provider would allow more.

**Keep keys secret.** If a key ends up in git, a log or a screenshot, delete it on the provider's page at once
and create a new one.

## License

Not chosen yet.
