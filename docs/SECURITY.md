# Security

Last updated 2026-12-08. Everything described here is built.

## Secrets

| Secret | Where it lives | Notes |
|---|---|---|
| `DB_PASSWORD` (and optional `TEST_DB_PASSWORD`) | `.env` or real env vars | Required; startup stops with a clear message if missing |
| `GROQ_API_KEY`, `GEMINI_API_KEY`, `ANTHROPIC_API_KEY` | `.env` or real env vars | Optional; a missing key makes that provider's models `available: false` |
| `CONNECTOR_API_KEYS` | `.env` or real env vars | Comma-separated caller keys; held in memory only as SHA-256 hashes; `CallerAuthProperties.toString()` shows only the count |

- `.env` is in `.gitignore`. Only `.env.example` (no real values) is committed.
- `application.yml` holds placeholders like `${GROQ_API_KEY:}`, never values.
- Keys must never appear in responses, logs, exception messages or `toString()`. `LlmProperties.Provider` and
  `ProviderSettings` override `toString()` to leave the key out; tests check this, and a test checks that
  `GET /api/v1/models` never contains a key or the word `apiKey`.

## Authentication and authorization

- **Off by default.** The service is meant to sit inside a team's own network, and every team has its own auth.
- **Optional caller keys (built):** if `CONNECTOR_API_KEYS` is set, `ApiKeyFilter` (registered on `/api/*`, first in
  the chain) requires a matching `X-API-Key` header on every `/api/**` request, including `/chat/stream`; otherwise
  `401` with `WWW-Authenticate: ApiKey header="X-API-Key"`. Both sides are trimmed, hashed with SHA-256 and compared
  with `MessageDigest.isEqual` against every key without an early exit. The presented key is never logged or
  echoed; rejections are logged as method + path only. `/actuator/health` stays open. Unset means no check, and the
  startup log says so.
- Server-to-server only: no CORS, and a key in a browser is not a secret.
- There are no users or roles. Anyone who can reach the API can spend every model's budget.

## Network exposure

- Binds to `127.0.0.1:8080` by default (`SERVER_ADDRESS`, `SERVER_PORT`). Changing it to `0.0.0.0` exposes it to
  the network; do that only behind auth (a gateway, mTLS, OAuth2, or at least `CONNECTOR_API_KEYS`).
- Actuator exposes only `health`.

## Sensitive data

- **Prompts and replies** pass through memory only. They are not stored and must never be logged.
- The ledger stores only model id, token counts, status and time. No prompt text, no caller identity.

## Third parties

Each provider receives the prompt text and its own API key, and nothing else from this service. Their data-use and
retention policies apply; check them before sending sensitive data. Ollama runs locally, so nothing leaves the machine.

## Threat notes

| Threat | Mitigation |
|---|---|
| Key leaked through logs or responses | Keys only from env vars; `toString()` overrides; response tests; provider error bodies are never copied into messages, causes, logs or responses (tested) |
| Key in URLs (proxy and server logs) | Gemini key goes in the `x-goog-api-key` header, never `?key=` |
| Anyone on the network spending budgets | `127.0.0.1` bind by default; optional `X-API-Key` (built, tested live); README warning |
| Runaway spend | Per-model daily/monthly token caps return `429` before the provider is called (tested live). Parallel calls can overshoot by about one call each |
| SQL injection | Fixed SQL with named parameters only (`JdbcClient`) |
| Timing attack on caller keys | SHA-256 both sides, constant-time compare against every key |
| Bad config reaching production | Startup validation fails fast on broken references and missing DB password |

## Hard rules

- Never commit `.env`, real keys or passwords.
- Never log a key, a password, prompt text or a raw provider response body.
- Never pass a provider's raw error body to the caller; map it to a `ProblemDetail`.
- Never put a key in a URL.
- Never remove the `127.0.0.1` default or the README warning.

## If a secret leaks

1. Revoke the key at the provider at once (Groq console, Google AI Studio, Claude Console) and create a new one.
2. Put the new key in `.env` and restart.
3. If it was committed, rotating it is enough to make the old one useless; also remove it from history if the repo
   is public. Check the provider's usage page for spend you don't recognise.
4. For a leaked DB password: `ALTER ROLE <login> WITH PASSWORD '...'`, update `.env`, restart.
