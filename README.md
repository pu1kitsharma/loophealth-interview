# Loop AI Build Round starter

Java Spring Boot API → PostgreSQL, with React + TypeScript + Vite UI.
QuickBite runs locally and uses Claude Opus for chat by default. The sample `items` API remains available.
See [spec.md](spec.md) for tool schemas, the confirmation flow and refund rules.
The previous Express implementation is preserved in `server/` as a reference; the default commands run Java.

## Start before the interview

Requirements: Java 21+ (verified locally with Java 25), Node/npm, Docker with Compose.
Maven is included through the Maven wrapper; no global Maven installation needed.

```sh
# Start Docker/Colima first if needed: colima start
npm run setup
npm run dev
```

Open http://localhost:5173. API health: http://localhost:4000/api/health.
Select Asha and try “Refund the missing Paneer Roll in O101”. Review the server card before confirming. Only confirmation writes a refund or review case. The operator feed shows every customer's activity. This session picker and global view are for local demos only.

### Chat models

Install the Claude Code CLI, sign in and verify with `claude auth status`. The default `quickbite.provider=claude` uses `quickbite.claude-model=opus`. Set `quickbite.claude-binary` if `claude` is outside the server PATH. Each step sends the customer message, bounded conversation history and current scoped tool results to Claude. The CLI runs with tools and session persistence disabled. Spring validates every proposed action.

Try “Gulab Jamun was missing from O101”. The order contains Paneer Roll and Cold Coffee. Neither can be substituted for Gulab Jamun. Item proposals require one matching purchased name and complaint in the current message. If the wording is ambiguous, restate the item, issue and order number.

For Apple Intelligence on macOS 26, run `sh backend/local/build.sh` then `QUICKBITE_PROVIDER=apple QUICKBITE_RUPEESPER1K=0 npm run dev`. Check availability with `backend/target/quickbite-model --check`. There is no automatic provider fallback. Restart Spring after changing backend code or configuration.

The default suite uses a fake model and disposable PostgreSQL databases named `loop_java_test`. Run `sh scripts/maven.sh -Dtest=ClaudeModelIT test` for an opt-in Claude test with demo orders, or `sh scripts/maven.sh -Dtest=LocalModelIT test` after building the Apple adapter.
The first setup downloads Java dependencies. They remain in ignored `.cache/` for subsequent runs.

```sh
npm run check            # frontend types/build + integration tests on real Postgres
npm run dev:api          # Java API only
npm run db:up            # start Postgres and optional Redis
npm run db:init          # idempotently create the Java dev/test databases
sh scripts/maven.sh package  # runnable jar in backend/target/
```

Postgres runs on localhost:5433, credentials `app/app`, development database `loop_java`, test database `loop_java_test`.
These local-only credentials are for interview development. Override `DB_URL` (JDBC URL), `DB_USER`, `DB_PASSWORD`, and `PORT` through the environment when needed.
Flyway applies numbered SQL migrations automatically on startup. Never modify an already applied migration.
Redis is available on :6380 but unused until a business requirement needs it.

## QuickBite safety and metrics

The local operator panel polls `GET /api/demo/metrics` every five seconds. Spring Actuator exposes the corresponding `quickbite.*` meters at `http://127.0.0.1:4000/actuator/metrics`. Counters restart with the JVM. The activity ledger and global daily spend survive restarts. These unauthenticated demo controls must stay on loopback.

Set these Spring properties in `backend/src/main/resources/application.properties` or override them at launch. Restart for changes to take effect. For example, run `QUICKBITE_MANUALREVIEW=true npm run dev` to route owned, valid refund targets to review without payment. Duplicate and inaccessible targets remain blocked.

| Property under `quickbite.` | Default | Meaning |
| --- | ---: | --- |
| `max-calls` | 6 | Attempts per message including retries, hard maximum 6 |
| `deadline-ms` / `call-timeout-ms` | 30000 / 12000 | Turn and single inference time budgets |
| `output-tokens` / `call-output-tokens` | 1440 / 240 | Output allocation per turn and per attempt |
| `session-tokens` / `messages-per-minute` | 100000 / 12 | HTTP session budget and rolling 60-second limit, shared across customer switches |
| `daily-rupees` / `rupees-per-1k` | 100 / 1 | Shared UTC-day ceiling and estimated price per thousand tokens. A zero ceiling stops calls even for a free model. |
| `manual-review` | false | Freeze automatic payouts |

Each attempt reserves 600 tokens for instructions and schema, one per three serialized UTF-8 bytes rounded up, and the full output allowance. Estimates include failed attempts. PostgreSQL reserves the priced amount atomically before inference. The default ₹1 per thousand tokens is an accounting estimate, independent of provider pricing. For metered providers, reconcile these estimates with actual provider usage before relying on them for billing.

Only HTTP 4xx responses are retried, after 100 and 200 ms, subject to remaining budgets. Local process errors and timeouts stop immediately. The customer can confirm a human case without further inference. Logs contain request and trace UUIDs and fixed status fields. No prompts or provider response bodies are logged.

## Code map

- `backend/src/main/java/com/loop/interview/ItemsController.java`: HTTP endpoints.
- `ItemsService.java`: input rules, parameterized SQL, transaction boundaries.
- `ApiErrors.java`: consistent `{error}` responses.
- `backend/src/main/resources/db/migration/`: schema migrations, DB constraints and indexes.
- `backend/src/test/`: API integration test using isolated `loop_java_test`.
- `web/src/api.ts`: typed frontend API client; `web/src/App.tsx`: QuickBite chat and operator UI.

## API

| Method | Path | Behavior |
|---|---|---|
| GET | /api/health | Checks DB connectivity |
| GET | /api/items?q=&status=&limit=10&offset=0 | `{data,total,limit,offset}` |
| GET | /api/items/{id} | One item or 404 |
| POST | /api/items | `{name,description?,status?}` → 201 |
| PATCH | /api/items/{id} | Partial update, explicit null clears description |
| DELETE | /api/items/{id} | 204 or 404 |

Statuses: `todo`, `in_progress`, `done`. Unknown fields, invalid status, blank names and malformed UUIDs return 400.

## Interview workflow and trade-offs

1. Clarify users, core workflows, business invariants and scope before coding.
2. Ask the agent: “Propose entities, DB constraints, endpoints and UI for [problem]. Explain trade-offs before implementing.”
3. Review the plan yourself: ownership, duplicate writes, concurrent updates, deletion semantics and failure states.
4. Implement one vertical slice at a time. Read the diff, run `npm run check`, and commit each working slice.
5. Demo the happy path and an invalid request. Explain what you intentionally deferred.

Spring JDBC keeps SQL visible and avoids ORM surprises; the cost is manual mapping and more boilerplate.
The small service combines persistence and business rules for rapid prototyping; extract repositories and typed DTOs as the domain grows.
PATCH locks the row within a transaction before merging fields, preventing lost changes between partial updates.
DB constraints enforce invariants even when writes bypass Java. Parameter binding avoids SQL injection.
Offset pagination is easy to demo but deep pages cost more; use cursor pagination at scale.
Leading-wildcard search needs a trigram index at scale. List data and count can briefly differ during concurrent writes.
TanStack Query invalidates cached lists after writes. Vite proxies `/api` to :4000.
There is no authentication yet: add authentication and per-record authorization before any real deployment.

## GitHub

Use the `pu1kitsharma` account and a `loophealth-interview` repository (https://github.com/pu1kitsharma/loophealth-interview).
Never commit `.env`, local caches, database volumes, or build output.
