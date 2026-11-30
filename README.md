# CleanCharge UK

**Live Application:** [Open CleanCharge UK](https://cleanchargeuk.pages.dev/)

[![CI](https://github.com/repomiloszpodsiadly/CleanChargeUK/actions/workflows/ci.yml/badge.svg)](https://github.com/repomiloszpodsiadly/CleanChargeUK/actions/workflows/ci.yml)

CleanCharge UK helps people explore Great Britain's electricity generation mix and plan charging during lower-carbon periods. The energy information comes from the NESO Carbon Intensity API. The charger catalogue and reservation system are demonstrations: they do not represent live hardware, control a vehicle, take payments or guarantee carbon savings.

## About the project

Electricity's carbon intensity changes over time and can differ across regions. CleanCharge UK brings generation data, regional context and charging-window recommendations into one place so users can explore those changes before making a charging plan. Separate demo reservations show how availability and booking ownership can work without implying that a real charger is connected.

## Features

- National and regional electricity generation information, with carbon-intensity and renewable-generation data where the source provides it.
- An interactive map of 14 approximate Great Britain DNO licence areas, with locality search and clear data-source attribution.
- Charging-window recommendations for a selected duration and region.
- A catalogue of 14 explicitly fictional demo chargers and interval availability.
- Reservation creation and physical deletion through an anonymous browser session.
- Clear loading, partial-data, stale-data and unavailable-data states.

## How it works

The Angular application requests normalized energy data from the Spring Boot API. The overview combines daily data, a regional forecast and the map; the planner ranks supported half-hour windows using the returned generation mix. Coverage and freshness remain visible so incomplete or old data is not presented as current certainty.

Reservations use a separate API path. The browser loads demo-charger availability, submits a requested interval, and treats the backend's committed response as confirmation. PostgreSQL enforces non-overlapping intervals even when concurrent requests race. Deleting a reservation removes its row and releases the interval. Reservation availability does not depend on energy forecasts.

## Technology stack

| Area | Technologies |
|---|---|
| Frontend | Angular, TypeScript, RxJS, Chart.js, MapLibre GL JS |
| Backend | Java, Spring Boot, Spring Security, Spring Data JPA |
| Database | PostgreSQL, Flyway, Testcontainers |
| Local runtime | Docker Compose, Nginx |
| Frontend toolchain | Node.js, npm |
| Backend build | Gradle |

Versions match the committed manifests and wrapper configuration.

## Architecture

```mermaid
flowchart LR
  Browser[Browser and Angular SPA]
  Pages[Cloudflare Pages static hosting]
  PagesAPI[Same-origin Pages API Function]
  Nginx[Local Nginx frontend and API proxy]
  Backend[Spring Boot API]
  Database[(PostgreSQL)]
  NESO[NESO Carbon Intensity API]

  Browser --> Pages
  Pages --> PagesAPI
  PagesAPI -->|HTTPS /api/*| Backend
  Browser -->|Local Docker Compose| Nginx
  Nginx -->|/api/*| Backend
  Backend --> Database
  Backend --> NESO
```

The Cloudflare Pages and Render configuration is prepared in the repository, but this diagram does not confirm that a public deployment is running. Nginx is part of the local Docker Compose setup; it is not shown as part of the Cloudflare path.

The backend is organized by feature: `energy`, `planner`, `geography`, `charging`, `identity` and `reservation`, with shared technical configuration under `shared`. The energy adapter normalizes provider responses at the boundary. A shared domain policy handles generation-slot validity, duplicates, overlaps and time-range filtering. The planner depends on the energy contract, while charging and reservations remain independent of energy availability.

On the frontend, the regional map component owns MapLibre lifecycle and presentation state. Geometry checks, catalog search and GeoJSON feature construction are separate helpers. The reservation component owns the session-aware mutation workflow; calendar calculations, history matching and planner handoff parsing are separate helpers. These boundaries keep pure calculations out of UI lifecycle code without moving state ownership out of the features.

## Engineering decisions

- Energy values are normalized before calculations so provider transport details do not spread through the application.
- Coverage, source freshness and missing forecast intervals are explicit. One request snapshot is used through each calculation, and caching and bounded retries limit unnecessary provider traffic.
- PostgreSQL constraints are the final guard against overlapping reservations. Owner and reservation locks serialize related writes, and reservation deletion is a physical, owner-scoped `DELETE`.
- Anonymous sessions use opaque random tokens. Only token hashes are stored in PostgreSQL; the token stays in an `HttpOnly` cookie.
- Same-origin API proxying avoids browser cross-origin configuration. Spring still validates authentication, CSRF tokens and the exact allowed `Origin`.
- Docker Compose and deterministic integration fixtures make the service interactions reproducible without cloud accounts.

## Getting started

### Run the complete local stack

Prerequisites: Git and Docker with the Compose plugin.

Clone the repository, then create local environment files from the templates. Set the same local password in the backend and PostgreSQL files.

```powershell
git clone https://github.com/repomiloszpodsiadly/CleanChargeUK.git
Set-Location CleanChargeUK
Copy-Item .env.example .env
Copy-Item .env.backend.example .env.backend
Copy-Item .env.postgres.example .env.postgres
docker compose up --build -d
```

Open [http://localhost:3000](http://localhost:3000). The backend readiness endpoint is [http://localhost:8080/actuator/health/readiness](http://localhost:8080/actuator/health/readiness). The database and backend host ports bind to loopback by default.

Stop the stack while retaining the local database volume:

```powershell
docker compose down
```

To remove the local database volume as well, use `docker compose down --volumes`.

### Develop the frontend locally

Prerequisites: Node.js 26.13.1 and npm 12.2.3. Start PostgreSQL and the backend in Docker, then run Angular's development server from the frontend directory:

```powershell
docker compose up --build -d postgres backend
Set-Location cleancharge-frontend
npm ci
npm start
```

Open [http://localhost:4200](http://localhost:4200). Angular proxies `/api/**` to `http://127.0.0.1:8080`; the backend's local allowed-origin defaults include this development origin.

### Backend development

The Gradle wrapper is at the repository root and uses a Java 21 toolchain. PostgreSQL must be available at the datasource address in the backend environment. The production profile is not required for local development.

Start PostgreSQL with `docker compose up -d postgres`. Before running the backend in the host process, set `SPRING_DATASOURCE_URL` to `jdbc:postgresql://localhost:5432/cleancharge`, set `SPRING_DATASOURCE_USERNAME` to the value of `POSTGRES_USER`, and set `SPRING_DATASOURCE_PASSWORD` to the same value as `POSTGRES_PASSWORD` in `.env.postgres`.

```powershell
./gradlew.bat :cleancharge-backend:bootRun
```

Environment files belong at the repository root. `.env.backend.example` and `.env.postgres.example` are Compose inputs; do not commit the local `.env`, `.env.backend` or `.env.postgres` files.

## API reference

Energy and demo-charger reads are public. Session and reservation writes require the anonymous session cookie, the CSRF cookie/header pair and an allowed exact `Origin`. Private reservation reads and deletion are scoped to the session owner. All timestamps use offset-bearing ISO-8601 values; reservation intervals are half-open, `[startAt, endAt)`.

| Method and route | Purpose |
|---|---|
| `GET /api/v1/energy/daily` | Current mix and three London-calendar days; optional `regionId` selects a region. |
| `GET /api/v1/energy/forecast?regionId=` | Half-hour forecast; omit `regionId` for national data. |
| `GET /api/v1/energy/regions` | The 14-region catalogue. |
| `GET /api/v1/energy/regions/forecast` | Batched forecast for all 14 regions. |
| `GET /api/v1/planner/optimal-window?hours=3&regionId=13` | Best supported charging window for 1–6 hours; `regionId` is optional. |
| `GET /api/v1/chargers?regionId=13` | Active synthetic demo chargers; `regionId` is optional. |
| `GET /api/v1/chargers/{id}` | One active demo charger. |
| `GET /api/v1/chargers/{id}/availability?from=...&to=...` | Busy intervals in a bounded time range; no owner or reservation IDs are exposed. |
| `GET /api/v1/session/csrf` | Bootstraps the readable CSRF cookie; returns `204`. |
| `POST /api/v1/session` | Creates or resumes an anonymous session; returns expiry and sets the HttpOnly cookie. |
| `POST /api/v1/reservations` | Creates a reservation; returns `201` after the database commit. Duration is 1–6 elapsed hours. |
| `GET /api/v1/reservations?page=0&size=50` | Owner-scoped, stable reservation history; optional `from` and `to` select overlaps. |
| `DELETE /api/v1/reservations/{id}` | Physically deletes an owned reservation and returns an empty `204`. Foreign, missing and repeated deletes have the same response. |

The history page size is capped at 100; optional calendar ranges are limited to eight elapsed days. The per-owner limit is ten reservations whose end time is still in the future. Unknown or foreign reservation IDs are not distinguished by DELETE responses.

## Testing and quality

The backend uses JUnit, PostgreSQL integration tests with Testcontainers and ArchUnit architecture tests. The frontend uses Angular component tests, lint and TypeScript checks. Proxy tests exercise the Cloudflare Pages handler, and the Compose verification runs the Nginx and Pages proxy paths against a disposable backend, PostgreSQL database and deterministic energy fixture. GitHub Actions runs separate backend, frontend and Compose jobs.

From the repository root:

```powershell
./gradlew.bat --no-daemon clean :cleancharge-backend:compileJava :cleancharge-backend:test :cleancharge-backend:bootJar
node scripts/ci/compose-verify.mjs
```

From `cleancharge-frontend`:

```powershell
npm ci
npm run lint
npm run typecheck
npm test -- --watch=false
npm run build
npm run test:proxy
```

Backend integration tests and the Compose verification require Docker. See the [CI workflow](.github/workflows/ci.yml) for the automated checks.

## Security

The backend uses stateless Spring Security and opaque 256-bit session tokens. PostgreSQL stores SHA-256 token hashes. Session cookies are host-only, `HttpOnly` and `SameSite=Lax`; production cookies use `Secure` and the `__Host-` prefix. State-changing requests require CSRF validation and an exact allowlisted `Origin`. Reservation ownership is resolved from the session, and API errors are sanitized Problem Details responses with `Cache-Control: no-store`.

The production profile requires an HTTPS public origin and PostgreSQL TLS with `sslmode=verify-full`. Health endpoints expose status only. The backend and frontend containers run as non-root users. These controls reduce risk but do not amount to a claim that the application is vulnerability-free.

## Performance

Regional forecasts are fetched as a bounded batch and cached with explicit freshness and maximum-staleness limits. Provider calls have bounded timeouts and retry behavior. No production latency or cold-start measurements are available for this submission.

## Deployment

The frontend is available at [cleanchargeuk.pages.dev](https://cleanchargeuk.pages.dev/). The Cloudflare Pages Function sends same-origin `/api/*` requests to the HTTPS backend configured with `BACKEND_ORIGIN`; the backend's `APP_PUBLIC_ORIGIN` must match the exact public frontend origin used for allowed write requests. A Render blueprint is included for the backend service. Local development and reproducible verification use Docker Compose.

Reservations use anonymous browser sessions without account recovery. If the session cookie is lost, that browser loses access to the owner's history; an existing reservation remains until its interval ends. Deleted reservations are removed from history and cannot be recovered through the application.

## Data sources and attribution

- Energy generation and carbon intensity: [NESO Carbon Intensity API](https://carbon-intensity.github.io/api-definitions/), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Attribution is also shown in the application footer.
- Regional boundaries: [NESO GB DNO Licence Areas](https://www.neso.energy/data-portal/gis-boundaries-gb-dno-license-areas/), under the [NESO Open Data Licence](https://www.neso.energy/data-portal/neso-open-licence). Source details and transformations are preserved in the [map data documentation](cleancharge-frontend/public/maps/README.md).
- Basemap: [OpenFreeMap](https://openfreemap.org/), [OpenMapTiles](https://openmaptiles.org/) and [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), credited in the map interface.

The project software is released under the [MIT License](LICENSE).
