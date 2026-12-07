# Database

Last updated 2026-12-06.

## Engine and connection

PostgreSQL, tested on 18 (the schema needs 11+ for `INCLUDE` indexes). No Docker: the app and the tests use a local
PostgreSQL service. Connection settings come from env vars (put them in `.env`, which is git-ignored; see
`.env.example`):

| Variable | Default | Used for |
|---|---|---|
| `DB_HOST` / `DB_PORT` | `localhost` / `5432` | Server |
| `DB_NAME` | `llm_connector` | App database |
| `DB_SCHEMA` | `public` | JDBC `currentSchema` **and** Flyway's schema |
| `DB_USERNAME` | `llm_connector` | Login |
| `DB_PASSWORD` | none | **Required**: startup stops with a clear message if it is empty |
| `TEST_DB_NAME` | `llm_connector_test` | Test database (profile `test`) |
| `TEST_DB_USERNAME` / `TEST_DB_PASSWORD` | fall back to `DB_USERNAME` / `DB_PASSWORD` | Test login |

The JDBC URL is built in `application.yml`:
`jdbc:postgresql://${DB_HOST}:${DB_PORT}/${DB_NAME}?currentSchema=${DB_SCHEMA}`.

Two databases, never mixed: `llm_connector` for the app and `llm_connector_test` for the tests. Setup SQL is in the
[README](../README.md#2-create-the-databases). A stricter setup (a schema such as `connector` and a login that can
only create objects there) works too: set `DB_SCHEMA=connector`.

## Tables

### `token_usage`

The ledger: one row per LLM call. Append-only; nothing updates or deletes rows.

| Column | Type | Notes |
|---|---|---|
| `id` | `bigint generated always as identity` | Primary key |
| `request_id` | `uuid not null unique` | One per call, so a call can never be counted twice |
| `model_id` | `text not null` | The connector's model id from config (e.g. `groq-gpt-oss-20b`), not the provider's |
| `prompt_tokens` | `integer not null`, `>= 0` | From the provider's response |
| `completion_tokens` | `integer not null`, `>= 0` | From the provider's response |
| `total_tokens` | `integer not null`, `= prompt_tokens + completion_tokens` | What budgets are counted in |
| `status` | `text not null`, one of `COMPLETED`, `ABORTED`, `USAGE_UNKNOWN` | Matches `UsageStatus` |
| `created_at` | `timestamptz not null` | Set by the app from its `Clock` (UTC), not by a DB default, so tests can control time |

No foreign keys: models and budgets live in config, not in the database. A row for a model later removed from
config stays in the ledger and is simply never queried.

## Indexes

| Index | Why |
|---|---|
| `token_usage_pkey` (`id`) | Primary key |
| `token_usage_request_id_key` (`request_id`) | Unique constraint |
| `token_usage_model_created_idx` on `(model_id, created_at) INCLUDE (total_tokens)` | Serves the budget query `sum(total_tokens) where model_id = ? and created_at >= ?` as an index-only scan |

## Queries

All SQL is in `UsageRepository`, with named parameters only (`JdbcClient`):
- insert one row;
- `select coalesce(sum(total_tokens), 0) from token_usage where model_id = :modelId and created_at >= :since`.

## Migrations

Flyway, run automatically at startup (app) and test context start (tests).
- Location: `src/main/resources/db/migration/`
- Naming: `V<n>__<what_it_does>.sql`, e.g. `V1__create_token_usage.sql`. Never edit a migration that has run
  anywhere; add a new one.
- Schema: Flyway uses `DB_SCHEMA` (`spring.flyway.default-schema`), and its history table lives there too.

## Seed data

None. Budgets come from config, so an empty ledger means "nothing used yet".

## Backup and restore

Nothing is built in. The ledger only matters for the current day and month, so losing it resets budgets to unused.
If you need it, back up with `pg_dump -Fc -d llm_connector -n <schema>` and restore with `pg_restore`.
Old rows can be deleted safely once they are older than the current month (no cleanup job exists yet).
