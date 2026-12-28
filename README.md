# Candor

A multi-user job application tracker, built as a production-style Java backend. Track applications on a Kanban board, see how your CV matches each job ad requirement by requirement, and draft cover letters built only from your real experience. Claude does the reading and writing, and code checks what it says.

The name is the point: *candor* means frankness. An application built on claims you can't back up falls apart in the interview, so Candor never lets the AI put words in your mouth.

Candor grew out of a single-user Node.js prototype (JobTrail). It keeps the prototype's features and adds what a personal project needs before it can serve real users: accounts, data isolation between users, a durable job queue for the slow AI calls, rate limiting, database migrations, containers and automated tests.

**Stack:** Java 21 · Spring Boot 4.1 (Spring Framework 7, Spring Security 7) · PostgreSQL 18 · Flyway · Hibernate 7 · Spring Session JDBC · Anthropic Java SDK · Testcontainers · ArchUnit · Docker Compose · GitHub Actions

---

## Features

- **Accounts.** Register and log in. Passwords are hashed with Argon2id. Sessions are stored in PostgreSQL, so they survive restarts and work across several app instances. Changing your password signs out your other devices. You can delete your account and everything in it.
- **Board.** Five columns (Saved, Applied, Interviewing, Offer, Rejected) with drag and drop. Moving a card to Applied stamps the date and schedules a follow-up a week later. Every move is kept in the job's history.
- **Match analysis.** Compares a CV with a job ad, requirement by requirement. You get a score, the keywords your CV is missing, a quote from your CV as evidence for each match, advice for each gap, rewrites of your own CV lines and a tailored summary.
- **Cover letters.** Pick the tone, length and language, and add your own notes. The letter builds on the verified matches.
- **CV checks.** Upload PDF, DOCX or TXT files. Each CV is checked for what trips up applicant tracking systems (ATS): image-only files, missing contact details, non-standard headings. You can correct the text the parser extracted.
- **Backup.** Export your account to JSON and import it again. Backups from the original single-user JobTrail import too.

### Why you can trust the analysis

The model must quote the CV as evidence, and `MatchScorer` checks every claim against the CV text before you see it:

- A "you have this" claim whose term and quote can't be found in the CV is downgraded to *partial* and flagged. An invented quote is never shown.
- A requirement marked "missing" that is literally in the CV is corrected to *match*.
- The score is a fixed formula, not something the model writes: required items weigh 3, nice-to-haves weigh 1, and partial coverage counts half. The same inputs always give the same number.
- A figure in a summary or letter that doesn't appear in your CV or your notes is flagged for you to check.
- Matching ignores Romanian diacritics (*experiență* = *experienta*) and handles names like `C++`, `C#`, `.NET`, `CI/CD`. "Java" never matches inside "JavaScript".

---

## Architecture

```mermaid
flowchart LR
    B[Browser<br/>vanilla JS SPA] -- session cookie + CSRF header --> W

    subgraph App["Spring Boot instance (any number of them)"]
        W[REST controllers] --> S[Services]
        S --> R[(Repositories)]
        S -- enqueue --> Q[AiTaskService]
        D[Dispatcher thread] -- claim with<br/>FOR UPDATE SKIP LOCKED --> PG
        D --> P[Worker pool] --> G[AiGateway<br/>Anthropic SDK]
        P -- result + completion,<br/>one transaction --> PG
    end

    R --> PG[(PostgreSQL<br/>row-level security)]
    Q --> PG
    G --> C[Claude API]
```

The code is organised by feature, not by layer:

| Package | Responsibility |
|---|---|
| `matching` | Pure domain: text normalisation, verifying the model's claims, scoring. Plain Java; ArchUnit enforces that it has no Spring or SDK dependencies. |
| `ai` | The `AiGateway` port and its Claude implementation, prompts, structured-output records. The only package allowed to touch the Anthropic SDK. |
| `task` | The PostgreSQL job queue: store, worker, processor, retry policy, quotas. |
| `job`, `cv`, `analysis`, `coverletter` | The features: entities, repositories, services, task handlers. |
| `workspace`, `backup` | The composition layer, which builds API responses from several features. No feature package depends on it. |
| `security`, `tenancy`, `ratelimit`, `common`, `config` | Cross-cutting concerns. |

`ArchitectureTest` checks these rules on every build. It also checks that the packages form no dependency cycles.

### Design decisions

**1. Data isolation in two independent layers.** Every repository query filters by the owner's `user_id`. Below that, PostgreSQL row-level security enforces the same rule on its own:

- When a transaction begins, `TenantAwareJpaTransactionManager` runs `set_config('app.user_id', …, true)`. The `true` makes the setting local to the transaction, so a pooled connection can never carry one user's identity into another user's request.
- Policies on every user-data table allow only that user's rows. A query that forgets its `WHERE` clause still sees only the current user's data.
- A query with **no** scope at all raises an error instead of quietly returning nothing. This rule caught a real bug while the project was being built: Spring Data JPA 4 no longer wraps read methods in a transaction, and a self-invoked `@Transactional` method was running its reads outside one.
- References between rows use composite foreign keys on `(id, user_id)`, so the database itself refuses to let a job point to another user's CV.
- The application connects as `candor_app`, a role that can only read and write rows. Migrations run as `candor_owner`. At startup the app warns if its database role would bypass RLS (a superuser or a role with `BYPASSRLS`).

**2. A job queue in PostgreSQL, not inside the HTTP request.** An AI call takes 10–60 seconds and can fail temporarily (rate limits, overload). Making that call inside the request would tie up a server thread, lose the work on a restart, and show the user a timeout instead of retrying. So a request inserts a row into `ai_tasks` and returns `202 Accepted`, and the page polls `/api/tasks/{id}`.

- Workers claim tasks with `UPDATE … FROM (SELECT … FOR UPDATE SKIP LOCKED) RETURNING`. Any number of workers on any number of instances never pick the same task. A test runs 8 threads against 60 tasks and finds no duplicates.
- A claimed task holds a **lease**. If its worker crashes, the lease expires and another worker takes the task over.
- **Fencing.** The result is written in the same transaction that marks the task succeeded, and only `WHERE locked_by = me`. A worker whose lease expired can't overwrite the result of the worker that took over.
- **Retries.** Failures are classified. Rate limits, overload and network errors are retried with exponential back-off and jitter, and the back-off respects the server's `Retry-After` header. A refusal or a rejected API key fails the task at once, so the queue never pays for the same doomed request twice.
- **Idempotency.** A partial unique index allows only one active task per job and type. Clicking "Analyze" twice returns the same task.
- **Fairness and cost.** Each user can have at most 3 tasks in progress and start 60 per rolling 24 hours. The checks run under a per-user advisory lock, so two simultaneous requests can't both slip under the limit.
- **Responsiveness.** The worker sleeps between polls, but a commit that enqueues a task on the same instance wakes it immediately.
- **Graceful shutdown.** The worker stops claiming and gives tasks in progress 30 seconds to finish. Anything still running after that is picked up through the lease.
- No database transaction is held open while waiting on the AI. Inputs are read in one short transaction, the call happens outside any transaction, and the result is written in another.

**3. Calling Claude.** The app uses the official Anthropic Java SDK with **structured outputs**: each call passes a Java record, the API constrains the reply to that record's JSON schema, and the SDK parses it. So the app never needs to ask for JSON in the prompt or re-ask when a reply fails to parse. Other details:

- The CV goes first in the request, with a cache breakpoint, so analysing several jobs against the same CV reads it from the prompt cache.
- Server-side `fallbacks` re-run a request that a safety classifier declines.
- Thinking effort is configurable (`medium` by default, `low` for simple extraction).
- Prompts are plain text files in `src/main/resources/prompts`.

**4. Authentication** uses Spring Security with server-side sessions. Since the page and the API share one origin, a session cookie (HttpOnly, SameSite=Lax) plus a CSRF token is simpler and safer than JWTs in browser storage. Other protections:

- A failed login gives the same answer whether the email exists or not, and an unknown email still costs one Argon2 verification, so response times don't reveal which emails have accounts.
- Five failures in a row lock the account for 15 minutes. The failure counter is a single atomic `UPDATE`, so parallel guessing can't lose increments.
- Logging in rotates the session id (against session fixation) and the CSRF token.
- Pages are served with a strict Content-Security-Policy (`script-src 'self'`, `frame-ancestors 'none'`).

**5. Rate limiting** uses token buckets, with two implementations behind one interface:

- **In memory**, with no I/O, for the general per-user API limit.
- **In PostgreSQL**, shared by all instances, for the limits that protect security or money: login and registration attempts per IP, and AI requests per user. The check-and-take is a single `INSERT … ON CONFLICT DO UPDATE … WHERE tokens >= 1`, so it is atomic without explicit locks. A test fires 40 concurrent requests at a bucket of 5 and exactly 5 succeed.

Rejected requests get `429` with `Retry-After` and `RateLimit-*` headers.

**6. The schema** is versioned with Flyway (`V1`–`V5`). Hibernate only validates it (`ddl-auto: validate`), so a mismatch between the entities and the schema stops the app at startup. Primary keys are **UUIDv7**: generated in the application, time-ordered so inserts stay at the end of the index, and still unguessable. Large documents (the analysis result, CV checks) are stored as `jsonb`, and the values the board needs (score, band) are copied into their own columns so it never parses JSON.

**7. Observability.** The app exposes Actuator health (liveness and readiness probes) and Prometheus metrics on a separate management port that is not published:

- `candor_ai_queue_depth`
- AI call latency and token use, per operation and outcome
- per-task timings
- rate-limit rejections

Every request gets an `X-Request-Id` that appears in every log line it produces.

---

## Running it

### With Docker (recommended)

You need Docker Desktop (or Docker Engine with the Compose plugin).

1. Create your configuration file:

   ```bash
   cp .env.example .env
   ```

   In Windows PowerShell: `Copy-Item .env.example .env`

2. Edit `.env`:
   - Set `CANDOR_AI_API_KEY` to your Claude API key (get one at [console.anthropic.com](https://console.anthropic.com) → API Keys). Without a key the board still works, but the AI features are switched off.
   - Change the passwords if the app will run anywhere beyond your own computer.

3. Start the database and the app:

   ```bash
   docker compose up --build
   ```

4. Open <http://localhost:8080> and create an account.

Data is kept in the `candor_db-data` volume. `docker compose down` keeps it; `docker compose down -v` deletes it.

### Without Docker for the app (development)

You need JDK 21 or newer. Maven isn't required: the project includes the Maven Wrapper.

1. Start only the database (the app's defaults match `.env.example`):

   ```bash
   docker compose up -d db
   ```

2. Set your Claude API key. In PowerShell:

   ```powershell
   $env:CANDOR_AI_API_KEY = "sk-ant-..."
   ```

   In bash:

   ```bash
   export CANDOR_AI_API_KEY=sk-ant-...
   ```

3. Run the app:

   ```bash
   ./mvnw spring-boot:run
   ```

   On Windows, use `.\mvnw.cmd spring-boot:run`.

Any other PostgreSQL 15+ works too. Create the two roles as `docker/postgres/init-roles.sh` does, then point `CANDOR_DB_URL` at it.

### Configuration

Every setting can be overridden with an environment variable. The main ones:

| Variable | Default | Meaning |
|---|---|---|
| `CANDOR_AI_API_KEY` | (empty) | Claude API key. Empty turns off the AI features. |
| `CANDOR_AI_MODEL` | `claude-opus-5-5` | Model used for every AI call. |
| `CANDOR_AI_EFFORT` | `medium` | Thinking effort: `low`, `medium`, `high`, `xhigh` or `max`. |
| `CANDOR_DB_URL` | `jdbc:postgresql://localhost:5432/candor` | JDBC URL of the database. |
| `CANDOR_DB_APP_USER` / `_PASSWORD` | `candor_app` | The runtime role, which is subject to RLS. |
| `CANDOR_DB_OWNER_USER` / `_PASSWORD` | `candor_owner` | The schema owner, used only for migrations. |
| `CANDOR_WORKER_ENABLED` | `true` | Set to `false` to run an instance that only serves the API. |
| `CANDOR_WORKER_CONCURRENCY` | `4` | AI tasks processed at the same time per instance. |
| `CANDOR_AI_DAILY_LIMIT` | `60` | AI requests per user per 24 hours. |
| `CANDOR_SECURE_COOKIES` | `false` | Set to `true` when the app is served over HTTPS. |
| `CANDOR_FORWARD_HEADERS` | `none` | Set to `native` behind a reverse proxy, so client IPs are read from `X-Forwarded-For`. |

All other settings (queue timings, rate limits, lockout, Argon2 parameters) are under `candor.*` in `src/main/resources/application.yml`, with comments. They are validated at startup.

---

## Tests

```bash
./mvnw verify        # Windows: .\mvnw.cmd verify
```

The command runs 115 tests.

**Unit tests (72)** run in `./mvnw test` and need no database. They cover:

- term matching (punctuation, word boundaries, diacritics)
- evidence verification and the scoring formula (ported from the original app's test suite)
- CV parsing (generated PDF and DOCX files, renamed and unsupported files)
- ATS checks, board ordering, retry back-off and the in-memory rate limiter
- error classification for AI calls and prompt rendering
- the architecture rules

**Integration tests (43)** start the whole application against a real PostgreSQL 18, which [Testcontainers](https://testcontainers.com) starts in Docker. They use real HTTP, real security filters, real row-level security and the real queue; only the AI provider is replaced by a controllable fake. They cover:

- registration, login, lockout, CSRF, logout, password change (other devices are signed out) and the cascade on account deletion
- isolation between users, both through the API and with deliberately unfiltered SQL against RLS, including "the scope doesn't leak to the next transaction on a pooled connection"
- the queue end to end: verification, idempotency, retries, permanent failures, quotas and cancellation
- the queue's SQL under concurrency: `SKIP LOCKED`, lease takeover, fencing, the shared rate limiter
- board ordering, including renumbering when the gap between positions runs out
- export and import, including a backup from the original JobTrail

The integration tests need Docker. Without it they are skipped, unless `CANDOR_TEST_DB_URL` points to an existing PostgreSQL. GitHub Actions runs everything on every push and also builds the Docker image.

---

## API

All endpoints are under `/api` and use JSON. Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem documents with a stable `code` field and a `detail` message you can show to the user. Every write needs the `X-XSRF-TOKEN` header, which carries the value of the `XSRF-TOKEN` cookie.

| Method | Path | |
|---|---|---|
| `POST` | `/api/auth/register`, `/api/auth/login`, `/api/auth/logout` | Account and session |
| `GET` / `PATCH` | `/api/auth/me` | Current user, rename |
| `POST` | `/api/auth/password`, `/api/auth/delete-account` | Change password, delete account |
| `GET` | `/api/board` | Cards, CVs, active AI tasks and funnel stats, in one call |
| `POST` / `GET` / `PATCH` / `DELETE` | `/api/jobs`, `/api/jobs/{id}` | Jobs |
| `PUT` | `/api/jobs/{id}/position` | Move to `{status, index}`; the server computes the position |
| `POST` | `/api/jobs/{id}/analysis` | Start an analysis (returns `202` and a task) |
| `POST` | `/api/jobs/{id}/cover-letter/generate` | Start a cover letter (returns `202` and a task) |
| `PUT` | `/api/jobs/{id}/cover-letter` | Save your edits to the letter |
| `POST` | `/api/jobs/extract-details` | Read the details from a job ad (returns `202` and a task) |
| `GET` / `POST` | `/api/tasks/{id}`, `/api/tasks/{id}/cancel` | Poll or cancel a task |
| `GET` | `/api/tasks`, `/api/tasks/usage` | Active tasks, AI usage |
| `GET` / `POST` / `PATCH` / `DELETE` | `/api/cvs`, `/api/cvs/{id}` | CVs (upload as multipart) |
| `GET` / `POST` | `/api/backup/export`, `/api/backup/import` | Backup |

---

## Project structure

```
Candor/
├── src/main/java/com/candor/
│   ├── matching/      # verification and scoring (pure Java)
│   ├── ai/            # AiGateway, Claude implementation, prompts, output schemas
│   ├── task/          # PostgreSQL job queue: store, worker, processor, back-off
│   ├── job/  cv/  analysis/  coverletter/   # features
│   ├── workspace/     # board and job-detail endpoints (composition)
│   ├── backup/        # export / import, incl. the legacy format
│   ├── security/      # sessions, Argon2, CSRF, lockout, account endpoints
│   ├── tenancy/       # tenant scope → PostgreSQL RLS
│   ├── ratelimit/     # token buckets: in memory and in PostgreSQL
│   └── common/  config/
├── src/main/resources/
│   ├── db/migration/  # Flyway V1–V5 (schema, queue, rate limits, RLS)
│   ├── prompts/       # system prompts
│   ├── static/        # front end: HTML, CSS, ES modules, no build step
│   └── application.yml
├── src/test/          # unit tests, integration tests, test support
├── docker/postgres/init-roles.sh
├── Dockerfile         # multi-stage, layered jar, non-root user
├── docker-compose.yml
└── .github/workflows/ci.yml
```

## Limits and next steps

- **Polling.** The page polls for task results. Server-Sent Events would push them instead.
- **Waking other instances.** Workers on other instances notice a new task within one poll interval (2 s). PostgreSQL `LISTEN/NOTIFY` would wake them immediately.
- **Scheduled cleanup** runs on every instance. That is safe, because each job is an idempotent single statement, but a lock such as ShedLock would make it run once.
- **Email.** There is no email verification or password reset, which would need an email provider.
- **Mobile.** Drag and drop needs a mouse or trackpad. On a phone, change the column from the job panel.

---

## Pushing to GitHub

1. Create an empty repository on GitHub, without a README, `.gitignore` or license: the project already has them.
2. In a terminal opened in the `Candor` folder, run:

   ```bash
   git init
   git add .
   git commit -m "Candor: multi-user job tracker on Spring Boot, PostgreSQL and Claude"
   git branch -M main
   git remote add origin https://github.com/<your-username>/<your-repo>.git
   git push -u origin main
   ```

3. Before the first push, run `git status` and check that `.env` is **not** listed. It is in `.gitignore`, so your API key and passwords stay on your computer.
4. After the push, the **Actions** tab on GitHub shows the CI run: the full test suite against a real PostgreSQL, plus the Docker image build.

---

[Commit history](https://github.com/YUStulinu/Candor/commits/main/) · [Contributors](https://github.com/YUStulinu/Candor/graphs/contributors)

## License

MIT ([LICENSE](LICENSE)).
