# Design system

Last updated 2026-12-08.

There is no UI. This service's "design" is its HTTP API, so this file defines the output formats every endpoint
must follow. No UI is planned.

## General rules

- JSON only (`application/json`), except `/chat/stream`, which is `text/event-stream`.
- Paths are versioned: `/api/v1/...`. A breaking change means `/api/v2`.
- Field names are `camelCase` (`providerModel`, `resetsAt`).
- Times are ISO-8601 UTC instants: `"2027-01-01T00:00:00Z"`.
- Token counts are integers. A missing optional object is `null`, not omitted.
- Lists keep config order.
- No response ever contains a key.

## `GET /api/v1/models` (built)

```json
[
  {
    "id": "groq-gpt-oss-20b",
    "provider": "groq",
    "providerModel": "openai/gpt-oss-20b",
    "available": false,
    "budget": {
      "daily": { "limit": 100000, "used": 150, "remaining": 99850, "resetsAt": "2027-01-01T00:00:00Z" },
      "monthly": null
    }
  }
]
```

`available` is false when the provider needs a key and has none. `remaining` is never below 0.

## `POST /api/v1/chat` (built)

Request: `{ "model"?: string, "messages": [{ "role": "system" | "user" | "assistant", "content": string }],
"maxTokens"?: int, "temperature"?: number }`. The model may also come from `?model=`.

Response: `{ "requestId": uuid, "model": string, "content": string, "finishReason": string,
"usage": { "promptTokens": int, "completionTokens": int, "totalTokens": int } | null }`.

`finishReason` is `stop`, `length`, `blocked` (provider refused the prompt) or the provider's own value in lower
case. `usage` is `null` when the provider reported none. `completionTokens` includes hidden thinking tokens.

## `POST /api/v1/chat/stream` (built)

Same request. Errors found before the stream starts (400, 404, 409, 429) are normal problem responses, not events.
Then `text/event-stream`:

- `delta`: `{"text": string}`, any number of times, in order.
- `:keep-alive` comment lines, at most every 5 s while the provider is busy without text. Clients ignore them.
- Exactly one closing event: `done` (`{"requestId", "model", "finishReason", "usage"}`, same meanings as `/chat`,
  `usage` may be `null`) or `error` (`{"title", "status", "detail"}`; 502 provider error, 504 provider silent for
  `read-timeout` or the 30-minute stream limit, 500 unexpected).

## Errors

RFC 9457 `application/problem+json`:

```json
{ "type": "about:blank", "title": "Budget exceeded", "status": 429,
  "detail": "Daily token budget for groq-gpt-oss-20b is used up", "instance": "/api/v1/chat" }
```

| Status | When |
|---|---|
| 400 | Invalid request body |
| 401 | `CONNECTOR_API_KEYS` set and `X-API-Key` missing or wrong; header `WWW-Authenticate: ApiKey header="X-API-Key"` |
| 404 | Unknown model id |
| 409 | Model's provider has no API key |
| 429 | Daily or monthly budget used up; `Retry-After` header in seconds until reset |
| 502 | Provider returned an error or could not be reached (its body is not passed on) |
| 504 | Provider timed out |

A 400 from body validation adds `"errors": ["field: message", ...]`. A 429 adds `"window": "daily" | "monthly"`
and `"resetsAt"`. `type` is omitted (it defaults to `about:blank`).

`detail` is written for the caller and never includes keys, prompts or provider response bodies.
