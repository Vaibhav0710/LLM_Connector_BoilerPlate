# LLM Connector

A starter service that connects your backend to LLM providers through one small, consistent API. Clone it, add your
API keys, and every service you own can list the available models, see how many tokens each one has left, and send
prompts. No service has to know each provider's API.

> **Status: all planned features work** (`GET /api/v1/models`, `POST /api/v1/chat`, `POST /api/v1/chat/stream`,
> token budgets, optional caller keys). Checked end to end against a local Ollama model and Google Gemini
> (`gemini-3.5-flash`, free tier). The Anthropic adapter is tested only against mock servers that use Anthropic's
> documented response formats (no key was used). See the [Roadmap](#roadmap).

**Contents:** [Why](#why) · [How it works](#how-it-works) · [Getting started](#getting-started) ·
[Getting API keys](#getting-api-keys) · [API](#api) · [Configuration](#configuration) ·
[Security](#security) · [Known limits](#known-limits) · [Troubleshooting](#troubleshooting) · [Roadmap](#roadmap)

**Deeper docs:** [requirements](docs/PRD.md) · [architecture](docs/ARCHITECTURE.md) · [database](docs/DATABASE.md) ·
[security](docs/SECURITY.md) · [API formats](docs/DESIGN_SYSTEM.md) · [code style](docs/CODE_STYLE.md) ·
[testing](docs/TESTING.md) · [project log](docs/BLACKBOOK.md)

## Why

Every provider has its own request format, streaming format and error shape, and most of them (OpenAI, Anthropic,
Gemini) have **no API that tells you how many tokens you have left**. This connector solves both:

- **One API for many providers.** OpenAI-compatible APIs (OpenAI, Groq, OpenRouter, Ollama and others), Anthropic and
  Google Gemini sit behind the same endpoints.
- **Token budgets you control.** Each model can have a daily and/or monthly token budget. The connector records the
  usage of every call in PostgreSQL and reports what is used and what is left. When a budget runs out, it refuses
  the call with a clear `429` instead of letting the bill grow.

## How it works

```
your service ──► POST /api/v1/chat ──► pick the model ──► check its budget ──► provider adapter ──► LLM API
                                       (404 / 409)        (429)                (502 / 504)
                                                                                     │
your service ◄──────────── reply + token usage ◄── record usage in PostgreSQL ◄─────┘
```

1. **Pick the model:** the `model` field in the body, else the `?model=` query parameter, else the configured default.
   An unknown id gives `404`; a model whose provider has no API key gives `409`.
2. **Check the budget:** the tokens used today and this month (UTC) are summed from the usage table. If a cap is
   reached, the call stops here with `429`.
3. **Call the provider** through the adapter for its protocol: OpenAI-compatible, Anthropic or Gemini.
4. **Record usage** from the provider's own token counts, then return the reply.

## Getting started

### 1. Requirements

| Tool | Needed for | Get it | Check |
|---|---|---|---|
| **Java 21** (JDK) | building and running | [Eclipse Temurin 21](https://adoptium.net/temurin/releases/?version=21) | `java -version` |
| **PostgreSQL** (any recent version; developed on 18) | the usage ledger | [postgresql.org/download](https://www.postgresql.org/download/) | `psql --version` |
| **Ollama** (optional) | the default model `local-qwen`, free and without a key | [ollama.com/download](https://ollama.com/download), then `ollama pull qwen3.5:4b` | `ollama list` |
| **Git** | cloning | [git-scm.com](https://git-scm.com/downloads) | `git --version` |

- Docker is not needed. Maven is not needed either: the project ships the Maven wrapper (`./mvnw`, or `mvnw.cmd`
  on Windows).
- Without Ollama the app still starts, but calls to `local-qwen` fail with `502` until it runs. To use a hosted
  model instead, add its key (see [Getting API keys](#getting-api-keys)) and name that model in your requests.
- **Windows PowerShell 5.1:** `curl` there is an alias for `Invoke-WebRequest`, not real curl. Use `curl.exe` for
  simple calls, and `Invoke-RestMethod` for calls with a JSON body (examples in step 5). Git Bash and WSL have real
  curl.

Get the code:

```bash
git clone https://github.com/Vaibhav0710/LLM_Connector_BoilerPlate.git
cd LLM_Connector_BoilerPlate
```

### 2. Create the databases

Open a SQL shell as a Postgres superuser and run the statements below. Use the Query Tool in pgAdmin, `psql -U postgres`
on Windows, or `sudo -u postgres psql` on Linux.

```sql
CREATE USER llm_connector WITH PASSWORD 'choose-a-strong-password';
CREATE DATABASE llm_connector      OWNER llm_connector;   -- the app's data
CREATE DATABASE llm_connector_test OWNER llm_connector;   -- used only by the tests
```

In pgAdmin, run each `CREATE DATABASE` on its own: it can't run inside a multi-statement transaction.

You don't create any tables: the app creates them itself with Flyway the first time it starts.

Check that the login works:

```bash
psql -h localhost -U llm_connector -d llm_connector -c "select current_user, version();"
```

On Windows, `psql.exe` is in `C:\Program Files\PostgreSQL\<version>\bin`, which is usually not on `PATH`.

### 3. Create your `.env`

```bash
cp .env.example .env          # Windows PowerShell: Copy-Item .env.example .env
```

Open `.env` and set `DB_PASSWORD` to the password from step 2. All settings are listed in
[Environment variables](#environment-variables). The file is git-ignored; never commit it.

### 4. Run the app

From the project folder (the app reads `.env` from the folder it is started in):

```bash
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

Check it is up. The health check includes the database connection:

```bash
curl http://127.0.0.1:8080/actuator/health        # PowerShell 5.1: curl.exe ...
# {"groups":["liveness","readiness"],"status":"UP"}
```

List the models and their budgets (see [`GET /api/v1/models`](#get-apiv1models)):

```bash
curl http://127.0.0.1:8080/api/v1/models
```

On the first start the app creates its `token_usage` table itself (Flyway). Stop it with `Ctrl+C`.

### 5. Send your first prompt

With the app running and Ollama started, send a message to the default model:

```bash
curl -X POST http://127.0.0.1:8080/api/v1/chat \
  -H "Content-Type: application/json" \
  -d '{"messages":[{"role":"user","content":"Say hello in five words."}]}'
```

Windows PowerShell 5.1 (it breaks the quotes in inline JSON for `curl.exe`, so use `Invoke-RestMethod`):

```powershell
$body = '{"messages":[{"role":"user","content":"Say hello in five words."}]}'
Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8080/api/v1/chat -ContentType 'application/json' -Body $body
```

The reply holds the text and the tokens used. `qwen3.5:4b` is a reasoning model: on a laptop a short answer can
take a minute and use a few thousand tokens of hidden thinking. If you set `maxTokens` too low, the thinking uses
it all and you get empty `content` with `finishReason: "length"`. Call `GET /api/v1/models` again to see the usage
counted (for models with a budget).

### 6. Run the tests

```bash
./mvnw clean verify                    # all tests + coverage report in target/site/jacoco/index.html
./mvnw test -Dtest=SomeTestClass       # one test class
./mvnw test -Dtest='SomeTestClass#someMethod'   # one test method
```

The tests use the `llm_connector_test` database from step 2, never the app's own database. Use `clean`: without
it, reports from deleted or renamed tests stay in `target/` and inflate the counts.

### 7. Build a jar (optional)

```bash
./mvnw clean package                   # runs the tests too; add -DskipTests to skip them
java -jar target/llm-connector-0.1.0-SNAPSHOT.jar
```

Start the jar from the project folder too, so it finds `.env`. Elsewhere, set the settings as real environment
variables instead (see [Environment variables](#environment-variables)).

## Getting API keys

You only need keys for the providers you use. A provider without a key doesn't break anything: its models show
`available: false`. Put each key in `.env`, then restart the app.

| Provider | Where to create the key | `.env` variable | Notes |
|---|---|---|---|
| **Ollama** (local) | No key needed | none | Install from [ollama.com](https://ollama.com), then `ollama pull qwen3.5:4b`. Runs on your machine at `http://localhost:11434`; the free way to try the connector. |
| **Groq** | [console.groq.com/keys](https://console.groq.com/keys) | `GROQ_API_KEY` | Free tier with rate limits. Models: [console.groq.com/docs/models](https://console.groq.com/docs/models). |
| **Google Gemini** | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) | `GEMINI_API_KEY` | Sign in with a Google account. Free tier with rate limits. |
| **Anthropic (Claude)** | [platform.claude.com/keys/api-keys](https://platform.claude.com/keys/api-keys) ([guide](https://platform.claude.com/docs/en/get-api-key)) | `ANTHROPIC_API_KEY` | Paid; needs credits on the account. |
| **OpenRouter** | [openrouter.ai/keys](https://openrouter.ai/keys) | your choice, e.g. `OPENROUTER_API_KEY` | OpenAI-compatible: add it as an `openai-compatible` provider with base URL `https://openrouter.ai/api/v1`. |

For each provider:

1. Sign in (or sign up) on the page in the table.
2. Create a new API key and copy it at once; most providers show it only one time.
3. Paste it into `.env`, for example `GROQ_API_KEY=gsk_...`, with no quotes and no spaces.
4. Restart the app. The provider's models now show `available: true` in `GET /api/v1/models`.

Free-tier limits change often, so check them on the provider's site. The connector's own token budgets are separate:
they protect you even when the provider would allow more.

**Keep keys secret.** If a key ends up in git, a log or a screenshot, delete it on the provider's page at once
and create a new one.

## API

Base URL: `http://127.0.0.1:8080`. If caller keys are switched on (see [Security](#security)), add
`-H "X-API-Key: <key>"` to every call.

### `GET /api/v1/models`

Lists every configured model, whether it can be used (its provider has a key), and its budget.

```bash
curl http://127.0.0.1:8080/api/v1/models
```

Real output of the shipped configuration, with only `.env`'s database settings filled in (first two models shown):

```json
[
  {
    "id": "local-qwen",
    "provider": "ollama",
    "providerModel": "qwen3.5:4b",
    "available": true,
    "budget": { "daily": null, "monthly": null }
  },
  {
    "id": "groq-gpt-oss-20b",
    "provider": "groq",
    "providerModel": "openai/gpt-oss-20b",
    "available": false,
    "budget": {
      "daily": { "limit": 100000, "used": 0, "remaining": 100000, "resetsAt": "2026-12-06T00:00:00Z" },
      "monthly": null
    }
  }
]
```

- `available` is `false` when the provider needs a key and has none.
- A `null` window means the model has no cap for it.
- `used` counts every recorded call since the window began; `remaining` never goes below `0`.
- **Windows are UTC.** A day runs 00:00–24:00 UTC and a month from the 1st, 00:00 UTC. In India (UTC+5:30) the
  daily budget therefore resets at **05:30 IST**, not at midnight.

### `POST /api/v1/chat`

Sends messages to a model and returns the full reply.

```bash
curl -X POST http://127.0.0.1:8080/api/v1/chat \
  -H "Content-Type: application/json" \
  -d '{
        "model": "groq-gpt-oss-20b",
        "messages": [
          { "role": "system", "content": "You are a helpful assistant." },
          { "role": "user", "content": "Explain idempotency in one paragraph." }
        ],
        "maxTokens": 500
      }'
```

| Field | Required | Meaning |
|---|---|---|
| `model` | no | Model id from `GET /api/v1/models`. Falls back to `?model=`, then to the configured default. |
| `messages` | yes | The conversation so far; `role` is `system`, `user` or `assistant`. |
| `maxTokens` | no | Cap on the reply length. Default: `llm.default-max-tokens` (4096). |
| `temperature` | no | Sampling temperature, sent where the provider accepts it (see [Known limits](#known-limits)). |

```json
{
  "requestId": "6f1c0e5a-2b7d-4c1e-9a43-0d8f6b2e7c11",
  "model": "groq-gpt-oss-20b",
  "content": "Idempotency means ...",
  "finishReason": "stop",
  "usage": { "promptTokens": 31, "completionTokens": 118, "totalTokens": 149 }
}
```

- `finishReason` is `stop` (finished), `length` (hit `maxTokens`), `blocked` (the provider refused the prompt), or
  the provider's own reason in lower case.
- `usage` is `null` when the provider reported none; the call is then recorded as `USAGE_UNKNOWN` with 0 tokens.
- `completionTokens` includes any hidden "thinking" tokens. A short answer from a reasoning model can cost several
  hundred tokens (a one-sentence reply from `qwen3.5:4b` used 480).
- `temperature` must be between 0 and 2. `messages` needs at least one `user` or `assistant` message.

### `POST /api/v1/chat/stream`

Same request body as `/chat`. The reply streams back as Server-Sent Events: one `delta` event per piece of text,
then a `done` event with the usage, or an `error` event if the provider fails part-way.

```bash
curl -N -X POST http://127.0.0.1:8080/api/v1/chat/stream \
  -H "Content-Type: application/json" \
  -d '{"messages":[{"role":"user","content":"Write a haiku about databases."}]}'
```

```
:keep-alive

event:delta
data: {"text":"Rows rest"}

event:done
data: {"requestId":"...","model":"local-qwen","finishReason":"stop","usage":{"promptTokens":14,"completionTokens":19,"totalTokens":33}}
```

- Errors found before the stream starts (bad body, unknown model, no key, budget used up) come back as normal HTTP
  errors with a problem body, not as events.
- After that the stream ends with exactly one `done` or one `error` event. `error` carries `title`, `status`
  (`502` provider error, `504` provider silent too long or the 30-minute stream limit reached) and `detail`.
- `:keep-alive` lines are SSE comments, which SSE clients ignore. They are sent at most every 5 s while the model
  is busy without sending text (hidden thinking), so a caller who has left is noticed and the provider call is
  stopped.
- A stream has no limit on its length as long as the provider keeps sending; it fails with `504` only when the
  provider sends nothing for `llm.http.read-timeout` (120 s). The whole stream is capped at 30 minutes.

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

## Configuration

### Environment variables

Set in `.env` (see `.env.example`) or as real environment variables, which take priority.

| Variable | Default | Meaning |
|---|---|---|
| `DB_HOST`, `DB_PORT` | `localhost`, `5432` | Where PostgreSQL runs |
| `DB_NAME` | `llm_connector` | The app's database |
| `DB_SCHEMA` | `public` | Schema for the tables; create it first if it isn't `public` |
| `DB_USERNAME` | `llm_connector` | Database login |
| `DB_PASSWORD` | none, **required** | Database password |
| `TEST_DB_NAME` | `llm_connector_test` | Database used by the tests |
| `TEST_DB_HOST`, `TEST_DB_PORT`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD` | same as the `DB_*` values | Only if the test database lives elsewhere or uses another login |
| `SERVER_ADDRESS` | `127.0.0.1` | Address the app listens on |
| `SERVER_PORT` | `8080` | Port the app listens on |
| `CONNECTOR_API_KEYS` | empty (no auth) | Comma-separated caller keys; when set, `/api/**` needs `X-API-Key` |
| `OLLAMA_BASE_URL` | `http://localhost:11434/v1` | Where your local Ollama runs |
| `GROQ_API_KEY`, `GEMINI_API_KEY`, `ANTHROPIC_API_KEY` | empty | Provider keys; a provider without its key has its models marked unavailable |

### Providers and models

Providers and models live under `llm:` in
[`src/main/resources/application.yml`](src/main/resources/application.yml); keys come only from environment
variables. This is the shipped configuration:

```yaml
llm:
  default-model: local-qwen        # used when a request names no model
  default-max-tokens: 4096         # used when a request sends no maxTokens
  http:
    connect-timeout: 10s
    read-timeout: 120s
  providers:
    ollama:
      type: openai-compatible
      base-url: ${OLLAMA_BASE_URL:http://localhost:11434/v1}
      api-key-required: false
    groq:
      type: openai-compatible
      base-url: https://api.groq.com/openai/v1
      api-key: ${GROQ_API_KEY:}
    gemini:
      type: gemini
      base-url: https://generativelanguage.googleapis.com
      api-key: ${GEMINI_API_KEY:}
    anthropic:
      type: anthropic
      base-url: https://api.anthropic.com
      api-key: ${ANTHROPIC_API_KEY:}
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

- A model without `daily-token-budget` / `monthly-token-budget` has no cap for that window. Budgets must be
  positive numbers.
- A provider needs a key unless it sets `api-key-required: false`. A provider without its key does not stop the
  service; its models show `available: false`.
- A mistake in the config stops the service at startup with a message naming the problem: a model pointing at a
  provider that doesn't exist, two models with the same `id`, a `default-model` that isn't in the list, a missing
  `base-url`, or an unknown `type`.
- `max-tokens-param` (OpenAI-compatible providers only) names the JSON field that carries the reply-length cap:
  `max_tokens` (default; Ollama, Groq, OpenRouter) or `max_completion_tokens`, which OpenAI's reasoning models need.
  Ollama ignores `max_completion_tokens`, so don't set it there.
- **Adding a provider** that speaks one of the three supported protocols (`openai-compatible`, `anthropic`,
  `gemini`) needs config only. A provider with a new protocol needs one adapter class.

## Security

**By default this service has no authentication**, because every team protects its services differently. Two
safeguards are built in:

- It listens on `127.0.0.1` only, so other machines cannot reach it unless you change `SERVER_ADDRESS`.
- Optional caller keys: set `CONNECTOR_API_KEYS` (comma-separated) and every `/api/**` request must send one of
  them in the `X-API-Key` header, or it gets `401`. `/actuator/health` stays open. Keys are kept only as SHA-256
  hashes and compared in constant time; the startup log says whether the check is on. Generate a key with
  `openssl rand -hex 32` (or `python -c "import secrets; print(secrets.token_hex(32))"`), and give each calling
  service its own key so one can be revoked alone.
- The keys are for **server-to-server** calls. There is no CORS support, and a key shipped to a browser is not a
  secret: put a backend in front for browser apps.

**Do not expose this service to the internet without authentication.** Anyone who can reach it can spend your
provider budgets. Replace or extend the key check with your own auth (OAuth2, mTLS, a gateway) as needed.

Keys are read only from the environment, and prompt text is never logged.

## Known limits

- **Budgets count tokens, not money.** Prices differ per model; set budgets with that in mind.
- **Budgets can overshoot slightly.** The budget is checked before a call, so calls running at the same time can
  each pass the check and go over the cap by up to one call each.
- **Stopped streams may be undercounted.** Providers report usage at the end of a stream. If the caller
  disconnects early, or the provider fails part-way, the call is recorded as `ABORTED` with whatever usage was
  known: the prompt tokens for Anthropic and Gemini, usually zero for OpenAI-compatible providers.
- **`temperature` is ignored for Anthropic models.** Anthropic rejects it on its current API version, so the
  connector drops it without an error; recent Gemini models ignore it too.
- **Failed calls are not counted.** A provider error or timeout records nothing, because the provider reports no
  usage for it, even though some providers may still bill part of it.
- **Blocked prompts are counted.** When Gemini blocks a prompt, the reply has empty `content` and
  `finishReason: "blocked"`, and the tokens Gemini reports are recorded.
- **Not in v1:** fallback to another model when one fails or is over budget, cost tracking in money, and tool or
  function calling.

## Troubleshooting

| Problem | Fix |
|---|---|
| `No database password configured. Set DB_PASSWORD in .env ...` | `.env` is missing, has no `DB_PASSWORD`, or the app was not started from the project folder. See step 3. |
| `password authentication failed for user "llm_connector"` | `DB_PASSWORD` doesn't match the password from step 2. Check it with the `psql` command in step 2. |
| `Invalid llm configuration: ...` or `Failed to bind properties under 'llm'` | A mistake in the `llm:` section of `application.yml`; the message names the setting. See [Providers and models](#providers-and-models). |
| Startup fails with `llm.models[0].id ... must not be blank` after setting something like `LLM_MODELS_0_DAILYTOKENBUDGET` | An environment variable or command-line value for one list item replaces the whole `llm.models` list, so the other fields are lost. Change budgets in `application.yml`, or supply the full list in an extra config file (`SPRING_CONFIG_ADDITIONAL_LOCATION`). |
| `502` with `Provider '<name>' answered HTTP 401` or `403` | The provider rejected the key. Check the key in `.env` and that it is still active. |
| `504` from `/chat` | The provider took longer than `llm.http.read-timeout` (120 s). Local models on a slow machine may need more: set `LLM_HTTP_READTIMEOUT=300s`. |
| `database "llm_connector" does not exist` | Run the SQL in step 2. |
| `Connection refused` on port 5432 | PostgreSQL isn't running, or runs on another host or port. Check `DB_HOST` / `DB_PORT`. On Windows, start the `postgresql-x64-<version>` service. |
| `Port 8080 was already in use` | Another program uses the port. Set `SERVER_PORT` in `.env`. |
| `./mvnw: Permission denied` (macOS, Linux) | Run `chmod +x mvnw` once, or use `sh mvnw ...`. |
| PowerShell: `Invoke-WebRequest : A parameter cannot be found that matches parameter name 'X'` | `curl` is an alias in Windows PowerShell 5.1. Type `curl.exe`, or use `Invoke-RestMethod` (see step 5). |
| `400 Failed to read request` from `curl.exe` in PowerShell | PowerShell 5.1 broke the quotes in the inline JSON. Use the `Invoke-RestMethod` form from step 5. |
| `502` with `Provider 'ollama' could not be reached` | Ollama isn't running, or the model isn't pulled. Start Ollama and run `ollama pull qwen3.5:4b`. |
| Empty `content` with `finishReason: "length"` | A reasoning model spent `maxTokens` on hidden thinking. Raise `maxTokens` or leave it out (default 4096). |
| `psql: command not found` (Windows) | Use the full path: `"C:\Program Files\PostgreSQL\<version>\bin\psql.exe"`. |

## Roadmap

- [x] Project skeleton (Java 21, Spring Boot 4.2), local PostgreSQL setup, health check
- [x] Provider and model configuration with startup checks
- [x] Usage table and `GET /api/v1/models` with daily and monthly budgets
- [x] `POST /api/v1/chat` with OpenAI-compatible, Anthropic and Gemini adapters
- [x] `POST /api/v1/chat/stream` (Server-Sent Events)
- [x] Optional caller API keys (`CONNECTOR_API_KEYS` / `X-API-Key`)
- [x] End-to-end check of `/chat` against a real local model (Ollama), including a live `429`
- [x] End-to-end check of `/chat/stream` (a 93 s stream, keep-alives, and a mid-stream hang-up recorded as aborted)
- [x] End-to-end check of the Gemini adapter against the real API (`/chat`, `/chat/stream`, multi-turn, `length`)
- [ ] End-to-end check of the Anthropic adapter (needs a paid key)

## Tech stack

Java 21 · Spring Boot 4.2 · PostgreSQL + Flyway · JUnit 5, WireMock · Maven

## License

[MIT](LICENSE): use, change and ship it in your own services, commercial ones included. Keep the copyright and
license notice in copies of the code.
