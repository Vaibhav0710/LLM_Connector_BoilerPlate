# Testing

Last updated 2026-12-08.

## Stack

JUnit 5, AssertJ, Mockito, Spring Boot test support (`MockMvcTester`, `ApplicationContextRunner`, `@JdbcTest`),
JaCoCo. WireMock 3.13.2 (`wiremock-standalone`) stands in for the providers.

## Running

```bash
./mvnw clean verify                             # all tests + coverage report at target/site/jacoco/index.html
./mvnw test -Dtest=ModelCatalogTest             # one class
./mvnw test -Dtest='ModelCatalogTest#resolve*'  # matching methods
```

Tests need the local `llm_connector_test` database and a DB password in `.env` (see
[DATABASE.md](DATABASE.md)). There is no Docker and no Testcontainers.

## Layout

Tests mirror the main packages under `src/test/java/dev/vaibhavjain/llmconnector/`.

| Class | Kind | Tests | What it covers |
|---|---|---|---|
| `LlmConnectorApplicationTests` | Full context | 2 | App starts; shipped models and default |
| `provider.ProviderSettingsTest` | Unit | 6 | Availability with and without keys; key hidden in `toString` |
| `model.ModelCatalogTest` | Unit | 10 | Resolve order (body, query, default), unknown id, unavailable model, config order, startup checks |
| `config.LlmConfigurationTest` | `ApplicationContextRunner` | 9 | Binding, defaults (incl. `max-tokens-param`), validation failures |
| `config.LlmPropertiesTest` | Unit | 1 | Provider `toString` has no key |
| `config.DatabasePasswordCheckTest` | Unit (`MockEnvironment`) | 4 | Missing, blank and present password |
| `usage.BudgetServiceTest` | Unit (Mockito, fixed `Clock`) | 9 | Day/month windows, rollover at 2026-12-31 22:30 UTC, no caps, remaining ≥ 0, `checkAvailable` refusals and `Retry-After` |
| `usage.UsageRepositoryTest` | `@JdbcTest` on the test DB | 4 | Insert, sum since, exclusions, duplicate `request_id` rejected |
| `provider.OpenAiCompatibleAdapterTest` | WireMock | 13 | Request body and Bearer key, `max_completion_tokens` option, usage, missing usage, error without body, no choices, timeout (incl. body stall), unreachable; streaming chunks, `stream_options.include_usage`, error status |
| `provider.AnthropicAdapterTest` | WireMock | 7 | Headers, top-level `system`, never `temperature`, text blocks, stop reasons, errors; stream events (input tokens from `message_start`, output from `message_delta`), mid-stream `error` event |
| `provider.GeminiAdapterTest` | WireMock | 9 | Key in header not URL, roles, `systemInstruction`, thinking tokens counted, blocked prompts, errors; `?alt=sse` stream, blocked stream |
| `provider.ProviderRegistryTest` | Unit | 3 | Lookup; startup failure on a missing or duplicate adapter |
| `provider.SseParserTest` | Unit | 7 | Data events, multi-line data, comments and event names ignored, CRLF, every line reported |
| `provider.ProviderStreamsTest` | Real JDK `HttpServer` | 9 | Steady stream longer than the idle timeout, silence, no headers, comment keep-alives, slow caller not counted, error status without body, handler exception passed through, no interrupt left behind |
| `chat.ChatServiceTest` | Unit (Mockito) | 14 | Default `maxTokens`, 409/429 before any provider call, nothing recorded on failure, `USAGE_UNKNOWN`, reply kept when the ledger write fails; streams: completed, caller left (`ABORTED` with usage so far), provider or unexpected failure after start, failure before start |
| `chat.ChatStreamTaskTest` | Unit (mock `SseEmitter`) | 4 | Keep-alive timing, a gone caller noticed by the keep-alive, the 30-minute limit sends `error` |
| `chat.ChatStreamControllerTest` | `@SpringBootTest` + MockMvc + WireMock on the test DB (not transactional; ledger emptied before and after) | 5 | `delta`…`done` and the ledger row, 404/429/400 as plain problems before the stream, provider error as an `error` event |
| `chat.ChatControllerTest` | `@SpringBootTest` + MockMvc + WireMock on the test DB | 10 | Every status (200, 400 ×3, 404, 409, 429 with `Retry-After`, 502, 504) and the ledger row |
| `web.ApiKeyFilterTest` | Unit (mock servlet request) | 9 | No keys = open, blank entries ignored, missing/wrong/partial/empty key = 401 with `WWW-Authenticate` and no echo, any configured key accepted, trimming both sides, `toString` hides keys |
| `web.ApiKeyAuthTest` | `@SpringBootTest` + MockMvc, keys on | 6 | `/models`, `/chat` and `/chat/stream` refused without a key, wrong key refused, right key served, health open |
| `api.ModelsControllerTest` | `@SpringBootTest` + MockMvc on the test DB | 6 | `/api/v1/models` shape, order, budgets, keys never exposed |

Status 2026-12-08: **147 tests in 21 classes, all passing (`./mvnw clean verify`); 96% instruction coverage.**

## Test environment and data

- Profile `test` (`src/test/resources/application-test.yml`) points at `llm_connector_test`. Every Spring test that
  touches the DB needs `@ActiveProfiles("test")`.
- DB tests roll back: `@JdbcTest` is transactional by default, and the controller tests are `@Transactional` and
  empty `token_usage` first (inside the same transaction).
- Time is fixed through the `Clock` bean: unit tests pass `Clock.fixed(...)`; Spring tests override it with a
  `@Primary` bean in a `@TestConfiguration`.
- Spring tests pin provider keys with `@SpringBootTest(properties = ...)` so a developer's real `.env` cannot change
  results.

## Faking external services

- Provider adapters are tested against WireMock, with response bodies shaped exactly as in each provider's
  official docs. Never invent fields.
- Only local Ollama can be tested live without a paid or personal key. Reports must say which adapters were tested
  only against WireMock. As of 2026-12-08: OpenAI-compatible checked live against Ollama, Gemini checked live
  against `gemini-3.5-flash` (free key); Anthropic only against WireMock (no key).
- Adapter tests use a 5 s read timeout so a cold first call never fails; only timeout tests use a short one.
- Stream timing is tested against a real JDK `HttpServer`, not WireMock: WireMock's chunked dribble holds the whole
  body back, so it cannot show the difference between a steady stream and a silent one (found 2026-12-08).

## Always test

- Model resolution order and every startup validation failure.
- Budget maths at window edges (day, month and year rollover) and the null-cap case.
- That no key appears in any response or `toString()`.
- Every error status (400, 404, 409, 429, 502, 504) once `/chat` exists, including `Retry-After` on 429.
- That one call writes exactly one ledger row, including aborted and usage-less streams.

## Rules

- Write the failing test first, then the code.
- Tests never touch the `llm_connector` app database and never call paid provider APIs.
- Test names describe behaviour, e.g. `dailyBudgetReflectsTodaysUsageOnly`.

## Manual checks

After a change that affects runtime behaviour, run the app (`./mvnw spring-boot:run`) and call the real endpoint,
e.g. `curl http://127.0.0.1:8080/api/v1/models`. Done for `/chat` on 2026-12-08: a real Ollama call wrote one
ledger row; a 50-token daily cap (set through an extra config file, see the README troubleshooting) returned 429 with
the right `Retry-After`; unknown model 404; provider without key 409; empty messages 400.
