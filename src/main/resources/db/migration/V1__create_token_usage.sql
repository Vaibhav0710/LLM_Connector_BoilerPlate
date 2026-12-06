-- One row per finished LLM call. Budgets are read by summing total_tokens per model over a time window.
create table token_usage (
    id                bigint generated always as identity primary key,
    request_id        uuid        not null unique,
    model_id          text        not null,
    prompt_tokens     integer     not null check (prompt_tokens >= 0),
    completion_tokens integer     not null check (completion_tokens >= 0),
    total_tokens      integer     not null check (total_tokens = prompt_tokens + completion_tokens),
    status            text        not null check (status in ('COMPLETED', 'ABORTED', 'USAGE_UNKNOWN')),
    created_at        timestamptz not null
);

-- Serves "sum of total_tokens for one model since an instant" from the index alone.
create index token_usage_model_created_idx on token_usage (model_id, created_at) include (total_tokens);
