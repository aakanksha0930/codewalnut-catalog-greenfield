# Design decisions

This is a local assignment, not a production deployment. Requirements are in [SPEC.md](SPEC.md).

## Status

All required features are implemented and tested against real MongoDB. Integration tests use the seven named fixtures; the browser tests, benchmark and measured query plans use the full 50,007-product seed. Everything was run on the Docker Compose stack. See the [work log](AGENTIC_WORK_LOG.md) for evidence.

## Architecture and request flow

```mermaid
sequenceDiagram
  participant B as Browser (React)
  participant A as Auth service :8081
  participant C as Catalog service :8082
  participant M as MongoDB
  B->>A: POST /api/auth/login
  A->>M: auth.users lookup by username
  A-->>B: signed JWT (30 min) + role
  B->>C: GET /api/products/search + Bearer JWT
  C->>C: verify signature, issuer, expiry, role
  C->>M: count + find on catalog.products
  C-->>B: one page of public fields + exact total
```

The browser uses relative `/api` paths, which the Vite dev proxy routes to the right service.

**Boundaries**
- Each service owns its own database. The catalog service never reads users; it relies only on the signed token.
- Controllers handle HTTP. `CatalogService` holds validation, query building and paging.
- `SearchResponse.ProductView` exposes only id, name, category and price, so `active` and `nameKey` do not leak.

## Security model

- **Login:** check the BCrypt hash, take the role from the stored account, and return the same 401 for an unknown user and a wrong password. Unknown users still trigger a BCrypt check, so timing does not reveal which names exist.
- **Token:** HS256, issuer `codewalnut-catalog`, 30-minute expiry, `roles` claim. Spring Security signs and verifies it; there is no custom cryptography.
- **Authorization:** search needs VIEWER or ADMIN; the visibility update needs ADMIN; every other product route is denied. Hiding a button in the UI is a convenience, not a control.
- **Sessions:** stateless. CSRF protection is off because the browser does not attach bearer tokens automatically, as it does cookies.
- **Browser storage:** token in memory only. This limits what an XSS bug can steal from storage, at the cost of signing in again after a refresh.

## Search query and indexes

Every search filters on `active: true`, optionally adds an exact category and a literal prefix on `nameKey`, then sorts by `nameKey`, `_id`. The `_id` tie-breaker keeps paging stable when names are equal, as with FIX-001 and FIX-002.

User input is trimmed, lowercased and quoted before it goes into an anchored, case-sensitive pattern. `A+B` and `.*` are therefore matched as plain text, and MongoDB can use the prefix as an index range.

| Index | Serves |
|---|---|
| `active, nameKey, _id` | Searches across all categories |
| `active, category, nameKey, _id` | Searches within one category |

Equality fields come first, then the field used for both prefix range and sort, so MongoDB should not need an in-memory sort. Two indexes are needed because the first cannot narrow by category and the second cannot return name order across all categories. The cost is extra storage and more index writes when visibility changes. Both are created at service startup.

**Paging:** `skip`/`limit` run in MongoDB, with size capped at 100 and page at 1000. An exact total needs a second query, which can scan many index entries for a broad search. Deep pages also get slower because skipped entries are still walked.

Query plans confirm that both indexes are used without an in-memory sort. Measurements are in [PERFORMANCE.md](PERFORMANCE.md).

## Error handling

| Status | When |
|---|---|
| 400 | Blank username or password; invalid page, size, category or search text; missing or invalid `active` |
| 401 | Missing, invalid or expired token; failed login |
| 403 | Valid token without the required role |
| 404 | Visibility update for an unknown product |

Search input is validated before MongoDB is queried. Jackson scalar coercion is off, so `"false"` or `0` is rejected where a Boolean is required.

## React state strategy

- Plain React state and effects; one search screen does not justify a state library.
- Debounce typing by about 300 ms. Changing the query or category resets the page to zero.
- Abort the previous request when a new one starts, and ignore any late response, so old results cannot replace newer ones or clear their loading state.
- A 401 clears the session and returns to sign-in. 403 and other failures show a visible message.
- After an admin hides a product, reload from the server rather than editing the local list, so the total stays correct.

## Test strategy

| Layer | Purpose |
|---|---|
| Unit | Password checks, validation, query construction, page maths, 404 handling |
| Web layer | Role rules and request validation through the Spring Security filter chain, using mock JWTs |
| Integration | Real HTTP, signed, tampered and expired tokens; filtering, sorting, paging and query plans on real MongoDB |
| Playwright | Sign-in, search, paging, debounce, delayed stale response, expired session, failure and retry, admin hide |

Mock JWTs bypass signature checks, and a mocked `MongoTemplate` cannot prove that a query returns the right products. The integration layer is needed for both.

## Alternatives considered

| Decision | Alternative | Why not here |
|---|---|---|
| Shared-secret HS256 | RS256 with a public key | Simpler for a local lab, but either service could issue tokens. RS256 is the better production choice. |
| `skip`/`limit` with exact total | Cursor paging | Scales better, but the API contract requires page numbers and totals. |
| Anchored prefix on `nameKey` | Text or Atlas Search | The spec asks for literal prefix matching only. |
| `MongoTemplate` | Repository query methods | Optional filters and the exact query shape stay visible in one place. |
| Indexes created at startup | Migration tool or seed script | Works on existing data with no extra tooling. In production, a controlled migration is safer. |

## Known gaps

- **Token expiry:** Spring Security allows 60 seconds of clock skew, so a token can work for up to a minute after it expires.
- **Deep results in the UI:** the API stops at page 1000, so a very broad search cannot be paged to the end.
- **Production:** TLS, MongoDB authentication, managed and rotated secrets, an identity provider, token revocation, login rate limiting, audit logs and monitoring are out of scope.
- **Role changes:** a changed role takes effect only when the current token expires, up to 30 minutes later.
