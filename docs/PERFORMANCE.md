# Performance evidence

On Docker Compose, both benchmarked searches have a p95 of 55 ms or less, against the 200 ms goal in the specification. Deep pages were checked with a query plan only, not benchmarked over HTTP.

## Environment
- AMD Ryzen 5 6600H, 15.2 GB usable RAM, SSD, Windows 11
- **Docker Compose:** Docker 29.10.2, Compose 5.8.1, MongoDB 7.0.50, 12 CPUs and 7.4 GB of memory available to Docker
- **Without Docker:** MongoDB 7.0.14 and both services run directly on the machine
- Full seed: 50,007 products, 47,064 of them active

## Benchmark
60 sequential requests after 5 warm-up requests, page 0, 20 results per page. Times are in milliseconds and include HTTP, token verification and both database queries.

| Setup | Search | Matches | p50 | p95 | max |
|---|---|---|---|---|---|
| Docker Compose | "Item 0" in TOOLS | 15,686 | 24.07 | 46.95 | 54.83 |
| Docker Compose | All active products | 47,064 | 32.08 | 54.45 | 63.54 |
| Without Docker | "Item 0" in TOOLS | 15,686 | 30.37 | 44.52 | 48.34 |
| Without Docker | All active products | 47,064 | 45.85 | 47.84 | 50.27 |

The setups use different MongoDB versions and were measured on different days, so the small differences between them should not be read as a comparison.

```sh
python3 scripts/benchmark.py --query "Item 0" --category TOOLS --runs 60 --warmup 5
python3 scripts/benchmark.py --query "" --category "" --runs 60 --warmup 5
```

**On Windows, use `127.0.0.1` instead of `localhost`.** With `localhost`, the same Docker search took about 2,064 ms because each new connection first tries IPv6, while Compose publishes the ports on IPv4 only. The delay is in connecting, not in the search. In PowerShell, set this before running the benchmark:

```powershell
$env:AUTH_URL="http://127.0.0.1:8081"; $env:CATALOG_URL="http://127.0.0.1:8082"
```

There is no "before" figure because the starter had no working search.

## Query plans
From `explain("executionStats")` on Docker Compose, one run each, using the API's filter, sort and limit. Every plan is an index scan with no collection scan and no in-memory sort.

| Search | Index | Page query: keys / docs / returned | Page ms | Count: keys / docs | Count ms |
|---|---|---|---|---|---|
| All active | `active_nameKey_id` | 20 / 20 / 20 | 1 | 47,065 / 0 | 19 |
| "item 0" | `active_nameKey_id` | 20 / 20 / 20 | 0 | 47,058 / 0 | 39 |
| "item 0" in TOOLS | `active_category_nameKey_id` | 20 / 20 / 20 | 0 | 15,686 / 0 | 14 |
| "alpha" in TOOLS | `active_category_nameKey_id` | 4 / 3 / 3 | 0 | 4 / 0 | 0 |
| All active, page 1000 | `active_nameKey_id` | 20,020 / 20 / 20 | 49 | 47,065 / 0 | 16 |

These times are single runs reported by MongoDB in whole milliseconds, so they are only a rough guide. The benchmark above is the reliable measurement.

## What this shows
- **The exact total is the main database cost.** Fetching a page reads 20 index entries, while counting reads about one entry per match. Counting never reads the documents themselves. If the catalog grew much larger, a capped or cached count would help, but the API contract requires an exact total.
- **Deep pages cost more.** Page 1000 walks 20,000 skipped entries and took 49 ms in the database. The page limit bounds this; cursor paging would avoid it but does not fit the page-number contract.
- **Two indexes are a deliberate trade-off.** Each serves one search shape in sorted order. In return they use storage, and each visibility change must update both.
