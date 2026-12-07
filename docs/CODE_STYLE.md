# Code style

Last updated 2026-12-06. No formatter or linter is configured yet; follow the existing code.

## Java

**Formatting.** 4-space indent, no tabs; lines up to about 120 characters; one top-level type per file; imports
sorted, no wildcards.

**Naming.** Classes are nouns (`ModelCatalog`, `BudgetService`); methods are verbs or questions (`resolve`,
`budgetOf`, `isAvailable`); constants `UPPER_SNAKE_CASE`; tests named for the behaviour
(`dailyBudgetReflectsTodaysUsageOnly`).

**Structure.** Package by feature (`api`, `config`, `model`, `provider`, `usage`, later `chat`, `web`), not by
layer type. Controllers stay thin and call one service. See [ARCHITECTURE.md](ARCHITECTURE.md).

**Patterns to use.**
- Records for data (`TokenUsage`, `ModelDefinition`, `ModelResponse`) and for `@ConfigurationProperties`.
- Constructor injection only; no field injection, no Lombok.
- `@Validated` configuration properties with Jakarta constraints, plus explicit startup checks for cross-references.
- `JdbcClient` with named parameters and SQL in text-block constants.
- Inject `Clock`; never call `Instant.now()` or `LocalDate.now()` without it.
- Early returns instead of deep nesting; methods under ~50 lines.

**Patterns to avoid.** JPA for this project; static mutable state; magic numbers (use named constants or config);
dead code, TODO stubs and commented-out code; catching and ignoring exceptions.

**Errors.** Specific exceptions (`UnknownModelException`, `InvalidLlmConfigException`); config errors fail at
startup with a message that says what to fix. Request errors become RFC 9457 `ProblemDetail` in one handler
(`web/ApiExceptionHandler`). Messages to callers never contain keys, prompts or raw provider bodies.

**Logging.** SLF4J. Never log keys, passwords, prompt text or provider response bodies. Override `toString()` on
any record that holds a secret.

**Comments.** A one-line Javadoc on each public class saying what it is for; comments explain why, not what.

**Dependencies.** Keep them few. No Spring AI or provider SDKs (see [BLACKBOOK.md](BLACKBOOK.md)). Versions come from
the Spring Boot parent unless a property pins them (`wiremock.version`).

## SQL

Lower-case keywords; one Flyway migration per change, named `V<n>__<what_it_does>.sql`; constraints in the table
definition; never edit a migration that has run.

## YAML

Kebab-case keys (`default-max-tokens`); secrets only as `${ENV_VAR:}` placeholders.

## Commits

`<type>: <description>` with type `feat`, `fix`, `refactor`, `docs`, `test`, `chore`, `perf` or `ci`. Small commits,
each one building and passing tests on its own. Plain messages, no trailers.
