# CleanCharge UK

CleanCharge UK is an Angular single-page application and Spring Boot API for UK electricity generation mix, lower-carbon charging-window recommendations, and reservations at a clearly labelled demo charger catalog. It reads the Carbon Intensity API; the demo catalog and reservations are not live charger telemetry or a vehicle scheduler.

## Local setup

Install Docker Desktop, Java 21, Node 26.13.1, and npm 12.2.3. The frontend pins Node in `cleancharge-frontend/.nvmrc`, npm in `package.json`, and rejects mismatched package-manager versions through `.npmrc`.

Copy `.env.example` to `.env`, `.env.backend.example` to `.env.backend`, and `.env.postgres.example` to `.env.postgres`. Set the same local database password in the backend and PostgreSQL files, then run:

```sh
docker compose -p cleancharge up --build -d
```

Open `http://localhost:3000`. Stop the stack with `docker compose -p cleancharge down`; this keeps its database volume. Add `-v` only when you intend to discard that project's local database. Compose projects isolate their networks and volumes and bind host ports to loopback.

For frontend development, start only PostgreSQL and the backend with `docker compose -p cleancharge up --build -d postgres backend`, then run `npm ci` and `npm start` in `cleancharge-frontend`. Angular proxies `/api/**` to the local backend.

## Build and test

The repository has one Gradle wrapper at its root (Gradle 9.9.2) and uses a Java 21 toolchain. From the repository root:

```sh
./gradlew --no-daemon :cleancharge-backend:test :cleancharge-backend:bootJar
```

On Windows, use `gradlew.bat`. Backend integration tests use Testcontainers and need Docker. For the frontend, run from `cleancharge-frontend`:

```sh
npm ci
npm run lint
npm run typecheck
npm test -- --watch=false
npm run test:proxy
npm run build
```

`node scripts/ci/compose-smoke.mjs` from the repository root builds and exercises an isolated disposable stack with a deterministic Carbon Intensity stub. It checks the nine-fuel mix and 55% clean share, national and region 6 data, exact DNO IDs 1–14, London-day slot denominators, planner horizon coverage, both forecast routes, actual/forecast separation, a partial regional record with explicit gaps, maximum batch payload, and canonical Problem Details trace IDs. It exercises both the local Nginx path and the production Pages handler against the running Spring backend, plus frontend root, deep links, health, API-only Pages routes and static security headers. The smoke test uses disposable ports and a unique Compose project and removes only that project and its volume on exit.

`npm run test:proxy` runs the Pages handler tests and a local Miniflare/workerd test of the production proxy, including real Workers `Headers` behavior for multiple `Set-Cookie` fields. The pinned local runtime (Miniflare 4.20260730.0 / workerd 1.20260730.1) currently supports compatibility date 2026-08-06; the production Pages configuration is dated 2026-11-25. This verifies handler behavior on an actual Workers runtime, but not behavior specific to the newer production compatibility date. These checks run locally and in the existing frontend CI job; they do not deploy the application or contact cloud services.

## Current API

- `GET /api/v1/energy/regions` returns the Carbon Intensity region catalog.
- `GET /api/v1/energy/daily` returns the current mix and three London-calendar days; optional `regionId` selects a region. Responses add snapshot freshness and separate generation/intensity fetch provenance.
- `GET /api/v1/energy/forecast?regionId=` returns a half-hour timeline for the next 48 hours; omitting `regionId` selects GB national data. The timeline includes only complete intervals at or after `asOf` whose end is inside the horizon (96 slots when aligned, usually 95 otherwise). Missing points remain explicit with `null` metric values. Carbon intensity keeps `actual` and `forecast` distinct in `gCO2/kWh`; zero is a real value.
- `GET /api/v1/energy/regions/forecast` returns all 14 DNO regions from one shared batch load. Its UTC `timeline` is common to all regions; each region's `slots` array is positionally aligned to that axis, so `(regionId, timeline[index])` identifies each value without repeating timestamps. Per-region generation and intensity coverage, freshness and fetch time are independent. Regions without data are still present with null values.
- `GET /api/v1/planner/optimal-window?hours=1..6` returns the best supported charging window; optional `regionId` selects a region. Responses retain the existing planner coverage fields and add snapshot freshness and metric provenance.
- `GET /api/v1/session/csrf` returns `204` and sets a readable CSRF cookie. HTTPS deployments use `__Host-XSRF-TOKEN`; local HTTP uses `XSRF-TOKEN`. Every unsafe JSON API request must send exactly one nonblank `X-XSRF-TOKEN` header and an allowed exact `Origin`; form and query parameters are never accepted as CSRF tokens.
- `POST /api/v1/session` returns `200 {"expiresAt":"..."}` and sets the `HttpOnly` `__Host-CCUK_SESSION` cookie over HTTPS or `CCUK_SESSION` for local HTTP. Both cookies are host-only, `Path=/`, and `SameSite=Lax`; production cookies are `Secure`. The opaque session token is stored only as a SHA-256 hash in PostgreSQL. Private reservation routes resolve the owner from this cookie; client-supplied owner IDs and identity headers are ignored.
- `GET /api/v1/chargers?regionId=13` returns active demo chargers, sorted by ID. `GET /api/v1/chargers/{id}` returns one active demo charger. `connector` uses `TYPE_2` or `CCS2`; `chargingType` is `AC` or `DC`; `source` is `DEMO`. `TYPE_2` should be displayed as “Type 2”. Charger powers and locations are synthetic catalogue data.
- `GET /api/v1/chargers/{id}/availability?from=...&to=...` requires offset-bearing ISO timestamps and a positive interval of at most eight elapsed days. It returns confirmed overlapping reservation bounds in UTC; intervals are half-open `[startAt,endAt)`, and the busy list contains no reservation or owner IDs. Empty means no known demo booking in that range, not that live hardware is available.
- `POST /api/v1/reservations` accepts `{"chargerId":"demo-manchester-01","startAt":"2026-11-30T12:30:00Z","durationHours":3}` and returns `201` only after commit. Duration is elapsed whole hours from 1 to 6; starts need not align to a half hour and have no 48-hour limit. At most 10 confirmed reservations whose `endAt` is still in the future may exist per anonymous owner.
- `GET /api/v1/reservations?page=0&size=50` returns the current owner's history in stable start-time/ID order (maximum page size 100). An optional `from`/`to` pair selects confirmed reservations that overlap the range, up to eight elapsed days. `POST /api/v1/reservations/{id}/cancel` keeps the row as history and is idempotent for its owner. Foreign and unknown IDs both return `404`.

Booking is anonymous, with no account or identity recovery. The UI shows the session expiry returned by the server. If the browser deletes or expires its session cookie, the old reservations remain stored but that browser can no longer access them; a new bootstrap creates a different owner. Reservations may end after session expiry and can then remain booked without being accessible to that browser. A proxy/network failure or malformed mutation response is treated as an unknown write outcome: the UI checks bounded pages of that same owner's history and never retries automatically. If history cannot prove the result, a new manual attempt stays blocked until the user explicitly acknowledges the risk. This in-memory recovery context is lost on page reload. Session creation is limited to 100 new identities per minute per backend process (fixed window, configurable with `SESSION_CREATION_LIMIT_PER_MINUTE`); the limiter does not use forwarded client IPs, is not a complete abuse control, and resets on process restart. Production uses the `__Host-` cookie names and local HTTP uses the unprefixed names; the frontend chooses the matching CSRF name from the page's HTTP/HTTPS scheme.

The reservation page currently provides a day calendar. The optional weekly overview remains deferred; unknown and incomplete availability are never shown as free.

CSRF remains an exact-origin, cookie-plus-header scheme; tokens are not cryptographically bound to the anonymous session. Signed session-bound CSRF is deferred for a separate review in CCUK-009.

The forecast endpoints accept no arbitrary historical range; `/energy/forecast` accepts only an optional single `regionId`, and the regional batch endpoint accepts no query parameters. Unsupported or repeated parameters use the normal HTTP 400 Problem Details response. Forecast requests are precise public GET allowlist entries. The full regional response is bounded to 96 half-hour values per region and is covered by a serialized-size assertion below the Pages proxy's 512 KiB response limit.

Energy data is provided by the [Carbon Intensity API from NESO](https://carbon-intensity.github.io/api-definitions/) under CC BY 4.0; the application links this attribution in its footer.

### CCUK-004 regional map

The Overview includes an interactive DNO map, and `/explore` opens the larger map with the same selection, metric and UTC half-hour forecast position. Both use one shared in-memory regional batch from `GET /api/v1/energy/regions/forecast`; the browser reuses successful data for five minutes and does not poll. Slider movement, playback, region selection and metric changes only read the loaded snapshot. Planning from the map selects the region in the existing planner; it does not reserve a charger.

Map rendering uses MapLibre GL JS 6.20.0 with the OpenFreeMap Fiord style. The basemap needs access to `tiles.openfreemap.org`; visible credits name OpenFreeMap, OpenMapTiles and OpenStreetMap. The 14 local DNO polygons come from the 2024 NESO GB DNO licence area dataset, transformed from EPSG:27700 to WGS84 and documented in [`cleancharge-frontend/public/maps/README.md`](cleancharge-frontend/public/maps/README.md). The source areas are approximate and should not be used to identify service for an individual address.

City discovery uses the shared local JSON catalogue of 44 approximate city-centre/locality points, verified against the committed polygons by [`python scripts/geo/validate_dno_city_catalog.py`](scripts/geo/validate_dno_city_catalog.py). Search supports locality names and aliases without an external geocoder; choosing a locality selects its DNO region and zooms to its point, while choosing a region fits its boundary. The full 14-region list remains usable when WebGL or the basemap is unavailable. These points are not address geocoding, charger locations or evidence of service at an individual address.

The clean-share scale interpolates 0/20/40/60/80/100% from red to turquoise. The separate carbon-intensity scale uses 0/50/100/200/300/450+ gCO2/kWh from green/turquoise through yellow/orange to red; lower intensity is cleaner. These are illustrative display thresholds, not NESO classifications or safety limits. They retain the masterplan's continuous clean-share scale, separate lower-green/higher-orange-red CO2 scale and neutral no-data treatment; no exact map-fill hex values are prescribed there. Numeric zero remains valid; missing, unknown-age and expired values use neutral grey. Carbon intensity uses forecast values for map colouring and keeps reported actual values separate in the detail panel.

Each regional metric ages from its own upstream `fetchedAt` timestamp, independently of when the browser received the batch. At five minutes the interface recommends a refresh; a value remains eligible for stale display through exactly 60 minutes, then becomes neutral and any retained number is labelled historical. The carbon-intensity secondary value is assessed independently while clean share is selected. Selected half-hours that have ended are labelled historical. These are local clock updates; they do not poll or request energy data. The map does not claim live charger telemetry or booking availability; the separate demo catalog labels its synthetic station data explicitly.

The map palette note is closed with the above documented semantic scales; browser visual acceptance remains open. R2's manual WebGL browser smoke and screenshots were not run in the coding session because interactive browser control is unavailable there. Unit tests, the production build and HTTP/Compose checks do not count as visual verification. Before visual acceptance, an owner should inspect the Nginx-served app at desktop/tablet/mobile widths, verify real labels/glyphs and CSP requests at the documented zoom bands, exercise city/region navigation, popup expiry, secondary-metric freshness and planner handoff, and save real screenshots. Do not treat this note as a visual pass.

### CCUK-005 charging and reservations

`/explore` adds one API-backed layer for the 14 explicitly fictional demo chargers. Markers and the keyboard-usable station list use the same catalogue; the map remains usable if the catalogue, WebGL, tiles or energy forecast fail. Station selection is independent of forecast requests. Each detail view says that chargers are demo entries with no physical charging or payment. Overview planner suggestions link to `/reservations` with only a regional or national scope, UTC start and elapsed duration; they are not charger-specific forecasts and never create a booking automatically.

The lazy `/reservations` page works without the map or NESO. Its calendar uses Europe/London local dates and UTC instants: local days can contain 23, 24 or 25 elapsed hours, and repeated autumn times are shown with their BST/GMT offsets. Users can choose any valid minute, not only half-hour starts, and durations are one to six elapsed hours. Availability is loaded from the booking API for the full proposed interval; only the backend's committed response confirms a reservation. An overlap returns `409`; the PostgreSQL `no_overlap` GiST exclusion constraint on charger and half-open time range is the final concurrency guard, including requests that race past the availability read. Cancelled bookings remain in the owner's history and release the interval.

The browser bootstraps an anonymous identity through the same-origin CSRF endpoint. The session secret stays in an `HttpOnly` cookie (`__Host-CCUK_SESSION` in production, `CCUK_SESSION` for local HTTP); JavaScript receives only its expiry time. Deleting or expiring the cookie loses access to that anonymous owner's history, and a new session is a different owner. Unverified create and cancel responses require a same-owner history check and an explicit acknowledgement before a new manual write; writes are never automatically retried, and a page reload loses pending recovery context. The 14 catalogue rows are seeded by Flyway migration V3 and are synthetic, not live charger availability.

#### CCUK-004 R2 local validation (2026-11-28)

Using the repository's pinned Node 26.13.1/npm 12.2.3 toolchain: frontend tests passed (71/71), proxy tests passed (12/12), lint and typecheck passed, and the production build passed. The backend wrapper rerun passed (139/139) and `bootJar` succeeded. `python scripts/geo/validate_dno_city_catalog.py` confirmed 44/44 locality points inside the unchanged 14 DNO polygons, with at least two localities per region and Belfast outside Great Britain. `node scripts/ci/compose-smoke.mjs` passed against the isolated Nginx, Pages-handler and Spring stack with deterministic fixture data; its disposable project and volume were removed. The build retains two existing CSS-size budget warnings in the dashboard and forecast-chart styles. These checks do not close browser QA-001: this session had no interactive browser-control tool, so no real WebGL/font/glyph inspection or viewport screenshots were captured.

Responses with missing or invalid upstream data are reported as unavailable rather than presented as successful forecasts. The planner uses a rolling 48-hour evaluation horizon and reports valid half-hour slots against the full slots eligible from the first boundary at or after `asOf` through the last slot ending inside that horizon (96 aligned, 95 non-aligned). A partial forecast can still produce a recommendation, described as best among the available data. Reservation and calendar operations use a separate bounded booking API and do not depend on forecast availability.

## Architecture and data

The backend keeps API, application, domain, and provider-adapter code separate. It normalizes external half-hour intervals into an immutable UTC-keyed snapshot before daily summaries and planner calculations. Generation and carbon intensity keep independent coverage and fetch provenance; provider publication timestamps are left unset when NESO does not supply them. PostgreSQL is used for the Flyway-managed `cleancharge` schema, including the charging demo catalog and booking identity/reservation tables. The `no_overlap` GiST exclusion constraint (enabled with PostgreSQL `btree_gist`) prevents concurrent confirmed intervals from overlapping for the same charger. Readiness reflects application startup and completed startup migrations; liveness does not call the database. `/actuator/health` hides component detail.

The snapshot cache uses one London-calendar three-day key per national scope or regional batch scope. A regional batch load is shared across DNO selections; it is not treated as national data. Fresh entries live for 5 minutes, last-known-good snapshots may be used for up to 60 minutes after a provider failure, the cache holds at most 64 entries by default (96 hard maximum), and at most four upstream loads run concurrently. Identical in-flight loads are shared. A valid partial refresh replaces the previous snapshot without borrowing older slots; a successful empty result is returned but does not erase the last-known-good entry. Stale regional fallback is returned only when the requested region has at least one usable metric. National generation and intensity requests retain independent coverage and fetch times; if one provider call fails, usable data from the other remains available to its matching forecast use, while generation-dependent daily/planner responses remain unavailable without generation. National cold loads make two provider requests (generation and intensity); regional cold loads make one batch request. Changing planner duration does not cause another fetch.

Micrometer records provider request counts, durations and errors; cache hit/miss, eviction, single-flight joins and stale responses; normalized forecast coverage; and API request duration by stable route. Endpoint, outcome, scope, metric and route tags use fixed bounded values. These meters are available to in-process registries and are not exposed through a public detailed Actuator endpoint; `/actuator` remains limited to health probes.

Each logical cache load has a maximum 15-second deadline that includes the bounded worker queue and provider retries. The Carbon Intensity adapter makes at most two attempts for a request, retrying only selected transient transport errors and HTTP 429/502/503/504. It honors `Retry-After` seconds or HTTP dates and does not retry when the remaining deadline cannot cover the delay and configured connection/read timeout budget. Other client errors and malformed JSON are not retried. Failed loads use only an eligible, scope-matched last-known-good snapshot; without usable fallback the API returns sanitized Problem Details with HTTP 503. Cache limits and the logical timeout are configurable through `ENERGY_CACHE_*` and `ENERGY_LOGICAL_LOAD_TIMEOUT` environment variables and are validated on startup.

Each snapshot is bounded to 150 half-hour slots; a regional batch has at most 14 DNO snapshots. At the hard cache limit, a conservative estimate of 1 KiB per regional slot is about 200 MiB for retained snapshots, plus at most four active provider responses and JVM overhead, within the 512 MiB hosting budget. Cache capacity and TTL settings are configurable through `ENERGY_CACHE_*` environment variables and are validated on startup.

### CCUK-003 MVP repair note (2026-11-28)

Cache refresh races now complete joined callers before releasing their flight, expired entries are removed conditionally, and stale reuse is capped at 60 minutes. A wholly malformed non-empty regional batch now follows the existing dependency-failure and eligible stale-fallback path, while valid empty responses and explicitly unavailable metrics remain distinct. The dashboard binds Chart.js to its canvas lifecycle, labels freshness as recorded at fetch, recommends a local refresh as data ages, marks expired timelines historical, and only highlights planner windows with matching generation fetch provenance. These changes do not add polling or change API contracts.

Validation for this repair worktree: backend tests (137), frontend tests (43), proxy tests (12), lint, typecheck, backend `bootJar`, production frontend build, and the isolated Compose smoke all passed. The manual browser smoke was not run in this environment. Accepted debt remains per-metric last-known-good fallback, cross-midnight fallback, byte-bounded upstream response reading, and verification of the three-day request against live NESO before deployment.

### Local API performance measurement

`node scripts/perf/energy-api-benchmark.mjs warm` sends 20 warmup requests and then 100 samples each for national daily, national planner and the full regional batch, sequentially through the local frontend proxy. It reports nearest-rank p95 latency, error count and maximum response size. Set `CLEANCHARGE_BASE_URL` when the app uses a different local port. The script also supports `cold-daily`, `cold-regional-batch` and `concurrent-regional-batch`; restart the backend between cold runs to clear its in-memory cache. The concurrent mode sends 25 requests together to one regional key. The deterministic Compose stub logs only bounded endpoint names, so its container log can confirm that a national cold load makes two provider calls and a regional batch cold load makes one; warm cache requests should add none. Do not use live NESO for repeatable latency measurements.

On 2026-11-27, measured from a Windows host through the local Docker Compose Nginx proxy to Spring Boot with Node 26.13.1, the 100-request warm p95 values were 9.80 ms for national daily, 7.08 ms for national planner and 13.66 ms for the full regional batch; all 300 measured requests succeeded. Maximum response sizes were 2,036 bytes, 523 bytes and 136,760 bytes respectively. One cold national daily request took 401.63 ms and one cold regional batch request took 658.76 ms. A 25-request concurrent cold regional batch had a 892.18 ms p95 and 0 errors. Stub logs across the cold runs recorded two national generation calls, two national intensity calls and two regional batch calls; the warm 100-sample runs added no provider calls. These local fixture measurements do not represent cloud latency or live NESO behavior.

All app API requests use relative `/api/...` URLs. Locally, Nginx proxies them to Spring. The Cloudflare Pages Function proxies the same prefix to one fixed HTTPS `BACKEND_ORIGIN`; it rejects missing or invalid configuration, only handles API routes, and returns sanitized Problem Details for unavailable or invalid upstream responses. Path segments allow only unreserved ASCII characters and do not allow percent encoding; encoded query values are forwarded unchanged. Spring remains responsible for API authorization.

The proxy currently supports the JSON API only. A future calendar export must use an endpoint-specific `text/calendar` allowlist with download headers and `no-store`, while retaining authentication and authorization. The proxy does not provide a generic HTML passthrough.

## Cloud deployment foundation

Cloudflare Pages, Render and Neon configuration is prepared in the repository. No provider accounts or services have been provisioned and no live deployment has been performed; deployment, public URLs, provider extension/TLS checks and cold-start/resource measurements are deferred by the owner to CCUK-009.

The backend `prod` profile requires `APP_PUBLIC_ORIGIN`, the canonical HTTPS NESO endpoint, and separate database credentials. A safe template is in `.env.backend.prod.example`. A startup guard validates the effective datasource settings before datasource beans are initialized: the PostgreSQL URL must contain exactly one unencoded `sslmode=verify-full` parameter, and custom driver properties, factories, hostname verifiers, alternate Hikari JDBC URLs, and separate Flyway connection overrides are rejected. Flyway inherits the validated primary datasource. The locked pgJDBC default SSL factory and hostname verifier provide certificate and host validation. State-changing requests, including session bootstrap, require an exact allowed `Origin`; this policy does not enable cross-origin browser access. The public origin is validated as an HTTPS origin and supplies the production write allowlist.

### Point-in-time dependency and secret review

On 2026-11-26, npm audit reported no known advisories in the frontend lockfile after targeted dependency updates; an OSV.dev batch check reported none across the 162 Maven versions in `cleancharge-backend/gradle.lockfile`. GitHub returned no open Dependabot or secret-scanning alerts, and a pattern-only scan of 32 reachable commits found no common provider-token or private-key markers. Docker Scout 1.21.0 required a Docker account and could not scan the container base images; their OS-package CVE status remains unverified.

The prepared Render service uses the repository root as Docker context, disables automatic deployment and sets JVM, Hikari, Tomcat, graceful-shutdown and production-profile values. The production container runs as a non-root user. For current CI results, inspect the active pull request and its linked runs from the [CI workflow](.github/workflows/ci.yml); this README does not treat an older commit's results as evidence for the current branch.

## Deployment references

- [Cloudflare Pages Angular setup](https://developers.cloudflare.com/pages/framework-guides/deploy-an-angular-site/)
- [Cloudflare Pages Function routing](https://developers.cloudflare.com/pages/functions/routing/)
- [Render Blueprint reference](https://render.com/docs/blueprint-spec)
- [Carbon Intensity API terms and definitions](https://carbon-intensity.github.io/api-definitions/)
- [PostgreSQL JDBC TLS modes](https://jdbc.postgresql.org/documentation/use/)
