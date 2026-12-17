# Loop AI Build Round starter

Java Spring Boot API → PostgreSQL, with React + TypeScript + Vite UI.
The `items` resource demonstrates create, read, update, delete, search, filtering and pagination.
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
Create an item, click its name and press Enter to rename it, change its status, then delete it.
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

## Code map

- `backend/src/main/java/com/loop/interview/ItemsController.java`: HTTP endpoints.
- `ItemsService.java`: input rules, parameterized SQL, transaction boundaries.
- `ApiErrors.java`: consistent `{error}` responses.
- `backend/src/main/resources/db/migration/`: schema migrations, DB constraints and indexes.
- `backend/src/test/`: API integration test using isolated `loop_java_test`.
- `web/src/api.ts`: typed frontend API client; `web/src/App.tsx`: CRUD UI.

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
