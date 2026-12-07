# Testing

Last updated 2026-12-06.

## Stack

JUnit 5, AssertJ, Mockito, Spring Boot test support (`MockMvcTester`, `ApplicationContextRunner`, `@JdbcTest`),
JaCoCo. WireMock 3.13.2 (`wiremock-standalone`) is in the build for the provider adapters (step 4).

## Running

```bash
./mvnw verify                                   # all tests + coverage report at target/site/jacoco/index.html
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
| `config.LlmConfigurationTest` | `ApplicationContextRunner` | 7 | Binding, defaults, validation failures |
| `config.LlmPropertiesTest` | Unit | 1 | Provider `toString` has no key |
| `config.DatabasePasswordCheckTest` | Unit (`MockEnvironment`) | 4 | Missing, blank and present password |
| `usage.BudgetServiceTest` | Unit (Mockito, fixed `Clock`) | 5 | Day/month windows, rollover at 2026-12-31 22:30 UTC, no caps, remaining ≥ 0 |
| `usage.UsageRepositoryTest` | `@JdbcTest` on the test DB | 4 | Insert, sum since, exclusions, duplicate `request_id` rejected |
| `api.ModelsControllerTest` | `@SpringBootTest` + MockMvc on the test DB | 6 | `/api/v1/models` shape, order, budgets, keys never exposed |

Status 2026-12-06: **45 tests, all passing; 98% instruction coverage.**

## Test environment and data

- Profile `test` (`src/test/resources/application-test.yml`) points at `llm_connector_test`. Every Spring test that
  touches the DB needs `@ActiveProfiles("test")`.
- DB tests roll back: `@JdbcTest` is transactional by default, and `ModelsControllerTest` is `@Transactional`.
- Time is fixed through the `Clock` bean: unit tests pass `Clock.fixed(...)`; Spring tests override it with a
  `@Primary` bean in a `@TestConfiguration`.
- Spring tests pin provider keys with `@SpringBootTest(properties = ...)` so a developer's real `.env` cannot change
  results.

## Faking external services

- Provider adapters (step 4) are tested against WireMock, with response bodies shaped exactly as in each provider's
  official docs. Never invent fields.
- Only local Ollama can be tested live without a paid or personal key. Reports must say which adapters were tested
  only against WireMock.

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
e.g. `curl http://127.0.0.1:8080/api/v1/models`. Planned end-to-end checks for `/chat`: a real Ollama call writes one
ledger row; a 50-token daily cap returns 429 on the second call; unknown model 404; provider without key 409.
