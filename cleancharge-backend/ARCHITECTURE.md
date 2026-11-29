# Backend architecture

The backend is organized by feature: `energy`, `planner`, `geography`, `charging`, `identity`, and `reservation`, with technical configuration in `shared`. `energy` owns normalized energy values, source acquisition, and daily aggregation. `planner` owns charging-window calculation and depends on the energy contract. `charging` owns the DB-seeded demo catalog; `identity` owns persistent anonymous browser identities; `reservation` owns booking persistence and rules. The Carbon Intensity adapter maps upstream response DTOs to immutable `GenerationSlot` domain values. `GenerationSlotPolicy` is the single pure domain policy for slot validity, duplicate handling, overlaps and time-range filtering; daily aggregation and planner calculations use it directly. HTTP response mapping stays at feature API boundaries, with transport values shared only when their contract is identical.

Business dates and the injected `Clock` use `Europe/London`. Energy calculations capture one instant and pass that snapshot through data retrieval and calculations; reservation commands deliberately recheck their start instant after the owner lock.

Canonical energy reads are `GET /api/v1/energy/daily`, `GET /api/v1/energy/regions`, and `GET /api/v1/planner/optimal-window?hours=&regionId=`. The frontend calls daily and planner endpoints directly, so there is no duplicate regional summary route or compatibility alias. Public routes are individually allowlisted, including the charging catalog/availability reads and `GET /api/v1/session/csrf`; session creation is `POST /api/v1/session` and is protected by CSRF plus an exact configured Origin. Private reservation routes require a DB-resolved `CCUK_SESSION`; unknown routes and methods remain denied. Errors use RFC 9457 Problem Details with the `code` extension, `Cache-Control: no-store`, and a correlated `traceId` that matches the `X-Trace-Id` response header. The `instance` contains only the request path. Actuator exposes health only.

Booking sessions contain a 32-byte cryptographically random URL-safe token in a host-only, `HttpOnly`, `SameSite=Lax`, 30-day cookie. PostgreSQL stores only its SHA-256 hash and retains the owner row after expiry so reservation history remains referentially intact. Losing the cookie loses access to that anonymous owner's reservations; no recovery identity exists. Writes require the configured exact `Origin` and Angular's raw `X-XSRF-TOKEN` value from its readable cookie. Production always marks both cookies `Secure`, regardless of proxy forwarding headers. New session creation is capped at 100 per minute per backend process and does not trust forwarded client IP headers.

Reservation creation validates an offset-bearing instant and 1–6 elapsed hours, then locks the authenticated owner row, rechecks the start instant, counts confirmed rows ending after the current instant, and flushes the insert before returning. The per-owner cap is ten. Cancellation takes locks in the same owner-then-reservation order, marks the row `CANCELLED` once, and retains it for history. PostgreSQL's `no_overlap` exclusion constraint is the final same-charger collision guard; an exclusion-check deadlock is retried once in a fresh transaction before the named conflict is translated to HTTP 409. Unknown and foreign reservation IDs share HTTP 404.

The demo booking API is independent of the energy and planner services. Public charger reads expose the 14 synthetic seed records; public availability reads return only confirmed `[startAt,endAt)` bounds with no reservation/owner IDs. Private reservation history is owner-scoped and ordered by start time then UUID. Calendar-range reads return confirmed overlaps only, use `endAt > from AND startAt < to`, and are bounded to eight elapsed days. Public and private booking responses are `no-store`; unavailable database errors are sanitized to 503.

## Carbon Intensity API contract

The integration follows the [official Carbon Intensity API definitions](https://carbon-intensity.github.io/api-definitions/). National generation mix uses `GET /generation/{from}/{to}`. Regional generation mix uses `GET /regional/intensity/{from}/{to}/regionid/{regionid}`; the documented regional forward forecast endpoint provides up to 48 hours. The national generation mix documentation does not define a dedicated forward generation-mix forecast route, so unavailable future intervals are not synthesized. Responses are UTC half-hour intervals.

The single backend catalog `GET /api/v1/energy/regions` exposes only the 14 Great Britain DNO regions (IDs 1 through 14) and provider short names. Canonical `regionId` parameters accept only these catalog IDs. Provider aggregate IDs 15 through 17 are not exposed as selectable regions. Northern Ireland is unsupported. Mix normalization rejects missing or invalid percentages, duplicate source labels, empty mixes, malformed intervals, conflicting slots and totals outside a 1.2 percentage-point tolerance. That tolerance accepts the official example payload, whose one-decimal fuel percentages total 98.9%; values are never rescaled. Unknown source labels are folded into `OTHER`, which is not considered clean, and their percentages remain in the total. The adapter drops malformed individual intervals while retaining independent valid slots and logs rejected, duplicate and out-of-range counts. A non-empty response with no valid in-range interval becomes a sanitized dependency failure; a genuinely empty interval list remains a valid empty result.

The `prod` Spring profile requires `APP_PUBLIC_ORIGIN`, separate datasource credentials, a PostgreSQL JDBC URL with `sslmode=verify-full`, and the canonical HTTPS NESO endpoint. `APP_PUBLIC_ORIGIN` is validated as HTTPS and is the sole allowed write origin in production; the same-origin Pages proxy remains the browser API path. Live provider configuration and database TLS/extension verification are deferred to CCUK-009.

### Energy daily response

`GET /api/v1/energy/daily` accepts optional `regionId`; omitted means national generation. The response has `source` (`carbon-intensity-api`), `asOf` (the server request's single injected-clock snapshot, not a provider fetch timestamp), nullable `regionId`, exact-slot `currentStatus`/mix/clean percentage, and exactly three London calendar dates in `days`. Each day has `expectedSlots`, `validSlots`, `coveragePercentage`, `status` (`COMPLETE`, `PARTIAL`, `UNAVAILABLE`), average `mix`, and nullable `cleanEnergyPercentage`. Shares and coverage use percentage points on a 0 to 100 scale. Expected slots come from London date boundaries, so daylight-saving days have 46 or 50 slots rather than 48. A valid slot contains every fuel category; missing categories are not treated as zero. Valid zero shares are returned as `0`. For a day with no valid slots, percentages are `null` and mix is empty; partial days average only comparable valid slots. Clean share is the sum of biomass, nuclear, hydro, wind and solar averages. Aggregation does not round intermediate values.

```json
{
  "source": "carbon-intensity-api",
  "asOf": "2025-01-01T12:00:00Z",
  "regionId": null,
  "currentStatus": "UNAVAILABLE",
  "currentMix": [],
  "currentCleanEnergyPercentage": null,
  "days": [{
    "date": "2025-01-01", "expectedSlots": 48, "validSlots": 24,
    "coveragePercentage": 50.0, "status": "PARTIAL",
    "mix": [{"fuel":"wind","percentage":60.0}], "cleanEnergyPercentage": 60.0
  }]
}
```

The example abbreviates `days`; production responses always contain exactly three entries. Current mix is only the interval satisfying `from <= asOf < to`; an absent or invalid containing interval is unavailable. Provider data that does not cover day three remains partial or unavailable instead of being replaced by a rolling planner response.

### Planner response

`GET /api/v1/planner/optimal-window?hours=1..6&regionId=` uses a rolling 48-hour horizon measured from the same `asOf` snapshot. Omit `regionId` for national data. Only complete, consecutive, non-overlapping half-hour intervals are eligible. Started intervals and candidates ending after the horizon are excluded. Window ends come from the final source interval. `asOf`, `start`, and `end` are UTC ISO instants; the elapsed start-to-end duration equals the requested integer hours. Exact decimal input shares are accumulated with `BigDecimal` for deterministic tie comparison; equal totals keep the earliest start. The response reports requested `hours` and `status` (`AVAILABLE` or `NO_WINDOW`). For `NO_WINDOW`, start, end and average are `null`; a provider transport or malformed-response failure remains a sanitized 503 and is not converted to `NO_WINDOW`.


Carbon API connection and response timeouts are configurable and validated at startup. The client does not retry failed requests, which keeps dependency failure bounded and visible.

## Database foundation

Flyway owns schema changes. V1 creates the `cleancharge` schema; V2 adds anonymous owners, chargers and reservations; V3 seeds 14 stable demo chargers. Hibernate validates mappings and does not modify the schema. PostgreSQL timestamps use UTC, while application-facing calendar dates use the UK business clock.

The P01 local PostgreSQL 16 integration verifies that Flyway installs `btree_gist` in `cleancharge` and that `no_overlap` rejects concurrent same-charger intervals. The production PostgreSQL provider's extension permission and TLS certificate behavior remain CCUK-009 checks; do not add a speculative fallback strategy.

## Historical handoff after CCUK-002

The merged CCUK-002 integration commit is the baseline for the later workstreams. CCUK-003 owns forecast batching, caching/freshness and later analytics; preserve region IDs 1–14, daily response and planner window semantics. CCUK-005 owns demo chargers, sessions, reservation/calendar APIs and its business-table migrations. The current CCUK-005 implementation uses the named `no_overlap` PostgreSQL constraint; production-provider verification remains a deployment gate.

Coordinate edits to root `build.gradle`, the Angular route and shared design tokens, Spring security/API wiring, deployment configuration and `.github/workflows/ci.yml`. Use a separate Git worktree and unique Compose project name per workstream so its PostgreSQL volume and network stay isolated. Local Compose credentials remain in ignored env files.

The planner and reservation engine measure elapsed time using UTC instants, so midnight and London DST transitions do not change requested duration. The upstream API may return less than the full three-day daily range or 48-hour planner horizon; energy responses expose available coverage and never fabricate missing intervals. Reservation writes remain usable when the energy provider is unavailable.

CCUK-003 owns forecast batching, cache policy and subsequent energy feature expansion. R03 establishes the daily coverage contract and correct rolling-window behavior without adding those later capabilities.
