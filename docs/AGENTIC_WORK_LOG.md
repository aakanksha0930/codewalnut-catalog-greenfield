# Agentic engineering evidence

"Agent check" means the coding agent ran the check. "Candidate review" records what I confirmed or rejected myself.

## Plan and acceptance criteria
Install prerequisites without replacing existing system tools or changing seed data, then build in this order:

| Step | SPEC criteria | Status |
|---|---|---|
| 1. Login: BCrypt, 30-minute JWT, identical 401s | A1 | Done, tested |
| 2. Catalog security and visibility update | A2 | Done, tested |
| 3. Search: validation, literal prefix, category, sort, paging | A3-A7 | Done, tested |
| 4. Indexes, query plans, benchmark on 50,007 products | A8 | Done, measured |
| 5. React UI | A9-A10 | Done, tested |
| 6. Run the full stack through Docker Compose | - | Done, tested |

The [README](../README.md#acceptance-coverage) maps each criterion to its tests.

## Agent interactions (at least 3 substantive examples)
| Task / prompt summary | Agent proposal | What I verified / rejected | Evidence (test / command / commit) |
|---|---|---|---|
| Test a draft of catalog search, role rules and indexes. | Create the indexes from a bean inside `CatalogApplication`. | Agent check: rejected. It broke the web-layer tests, which load the application class without MongoDB. The bean now has its own configuration class. Candidate review: I agree with keeping index creation outside the application class: I confirmed `CatalogApplication` only boots Spring and `CatalogIndexConfiguration` owns index creation. `mvn -pl catalog-service test` passed 15 tests. Mongo was running during my check, so I did not independently reproduce the reported no-Mongo failure. | 3 `CatalogSecurityTest` errors before the move; all pass after. |
| Check the rule that a wrong type for `active` returns 400. | Rely on the starter's `Boolean` field and null check. | Agent check: rejected. `"false"` and `0` returned 204. Scalar coercion is now disabled in Jackson. Candidate review: accepted; I ran `mvn -pl catalog-service test` (15 passed), and its 9 security tests include missing, null, `"false"` and `0` bodies. The output showed Jackson rejecting the string and integer coercions. | Temporary test showed 204 before; `CatalogSecurityTest.nonBooleanVisibilityIsRejected` passes now. |
| Prevent stale search results and a request per keystroke. | Debounce by 300 ms, abort older requests, and ignore any aborted response. | Agent check: accepted after removing both protections in a separate copy to see whether the tests noticed. Candidate review: I agree with both safeguards: `Search.jsx` cancels older requests, and the browser test deliberately ignores fetch cancellation before releasing the old response. The existing Playwright result says passed with no failed tests. My targeted rerun under Node 26.14.0 stalled without test output, so I could not reproduce that result in this review. | Both Playwright tests failed on the broken copy (old results replaced new ones) and pass on the real code. Follow-up agent check after the candidate's stalled rerun: the same two tests passed in 12 s under Node 22.24.0 and hung for 40 s, until stopped, under Node 26.14.0. |
| Find out why the Docker stack would not start. | Use Compose for MongoDB and the signing secret. | Agent check: the engine did not respond and WSL was not installed, the likely cause. A portable MongoDB was used until WSL was installed and the computer restarted, which fixed it. Candidate review: accepted that Compose now works; I saw all four services running, Mongo healthy, and `countDocuments({})` return 50,007. | Before: `docker info` gave no output in 45 s. After: `docker compose up --build` started all four services with 50,007 products. |
| Explain why the first Docker benchmark took 2 seconds per search. | Suspect the connection rather than the query. | Agent check: confirmed. On Windows, `localhost` tries IPv6 first, but Compose publishes the ports on IPv4 only. Candidate review: I accept `127.0.0.1` as the measured workaround; Compose binds the published ports to IPv4 and the recorded p50s are 2,064 ms via `localhost` versus 24 ms via `127.0.0.1`. I challenge the specific IPv6-first explanation: those timings support a connection delay but do not show which address was attempted first. I did not rerun the benchmark. | Same stack and search: p50 2,064 ms through `localhost`, 24 ms through `127.0.0.1`. Follow-up agent check after the candidate's challenge: Python resolves `localhost` to `::1` first; a refused connection to `::1` took 2,033-2,048 ms, while `127.0.0.1` connected in under 1 ms (3 attempts each). |

## Decision / trade-off log
| Decision | Alternatives | Why | Risk / mitigation |
|---|---|---|---|
| Integration tests use a running MongoDB and run under `mvn verify`. | Testcontainers; mocks only. | They work with Compose or any local MongoDB, and fail visibly if it is missing. | They need MongoDB started first. Each run uses its own database and drops it. |
| Run one BCrypt check even for unknown usernames. | Return 401 immediately. | Response time should not reveal which usernames exist. | Slightly more CPU per failed login; rate limiting is still a production gap. |
| Reject NUL characters in the search text with 400. | Let the query run. | MongoDB cannot encode NUL in a regular expression, so it would fail as a server error. | Covered by unit and integration tests. |
| Keep system Node 26 and install Node 22.24.0 beside it. | Replace Node 26. | Preserves the existing system runtime. | Shells find Node 26 first, so put Node 22 on PATH for this project. |

Application design is covered in [DECISIONS.md](DECISIONS.md).

## Test and performance evidence
Environment: Windows 11, Docker 29.10.2 with Compose 5.8.1, MongoDB 7.0.50, 50,007 products. Tests ran from the host with JDK 21.0.10, Maven 3.9.15 and Node 22.24.0. The same tests also passed earlier without Docker.

| Command | Result |
|---|---|
| `docker compose up --build` | All four services started |
| `mvn verify` | 17 unit and web-layer tests and 19 integration tests passed |
| `npm run build` | Passed |
| `npm run test:e2e` | 9 passed |
| `scripts/benchmark.py`, 60 runs | p95 46.95 ms ("Item 0" in TOOLS) and 54.45 ms (all products), using `127.0.0.1`; details in [PERFORMANCE.md](PERFORMANCE.md) |

- Known limitations, unverified assumptions:
  - Tests ran on one Windows machine and in Chromium only.
  - Playwright 1.52 stalls under Node 26.14.0, both installing browsers and running tests, and works under Node 22.24.0. The underlying incompatibility was not investigated.
- Next steps if more time: add login rate limiting and run the tests automatically in CI.
