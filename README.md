# CleanCharge UK

CleanCharge UK is an Angular single-page application and Spring Boot API for UK electricity generation mix and lower-carbon charging-window recommendations. It reads the Carbon Intensity API; it does not reserve a charger or schedule a vehicle.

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

`node scripts/ci/compose-smoke.mjs` from the repository root builds and exercises an isolated disposable stack with a deterministic Carbon Intensity stub. It checks the nine-fuel mix and 55% clean share, national and region 6 data, exact DNO IDs 1–14, London-day slot denominators and full coverage, planner horizon coverage, and canonical Problem Details trace IDs. It exercises both the local Nginx path and the production Pages handler against the running Spring backend, plus frontend root, deep links, health, API-only Pages routes and static security headers. The smoke test uses disposable ports and a unique Compose project and removes only that project and its volume on exit.

`npm run test:proxy` runs the Pages handler tests and a local Miniflare/workerd test of the production proxy, including real Workers `Headers` behavior for multiple `Set-Cookie` fields. The pinned local runtime (Miniflare 4.20260730.0 / workerd 1.20260730.1) currently supports compatibility date 2026-08-06; the production Pages configuration is dated 2026-11-25. This verifies handler behavior on an actual Workers runtime, but not behavior specific to the newer production compatibility date. These checks run locally and in the existing frontend CI job; they do not deploy the application or contact cloud services.

## Current API

- `GET /api/v1/energy/regions` returns the Carbon Intensity region catalog.
- `GET /api/v1/energy/daily` returns the current mix and daily summaries; optional `regionId` selects a region.
- `GET /api/v1/planner/optimal-window?hours=1..6` returns the best supported charging window; optional `regionId` selects a region.

Energy data is provided by the [Carbon Intensity API from NESO](https://carbon-intensity.github.io/api-definitions/) under CC BY 4.0; the application links this attribution in its footer.

Responses with missing or invalid upstream data are reported as unavailable rather than presented as successful forecasts. The planner uses a 48-hour upstream horizon and reports valid half-hour slots against the full slots eligible from the first boundary at or after the snapshot through the last slot ending inside that horizon (96 aligned, 95 non-aligned). A partial forecast can still produce a recommendation, described as best among the available data. Regional calendars, reservations, vehicle scheduling, and forecast batching/cache work belong to later tracks.

## Architecture and data

The backend keeps API, application, domain, and provider-adapter code separate. It normalizes the external provider's half-hour intervals before daily summaries and planner calculations. PostgreSQL is used for the Flyway-managed `cleancharge` schema; there are no reservation tables in this track. Readiness reflects application startup and completed startup migrations; liveness does not call the database. `/actuator/health` hides component detail.

All app API requests use relative `/api/...` URLs. Locally, Nginx proxies them to Spring. The Cloudflare Pages Function proxies the same prefix to one fixed HTTPS `BACKEND_ORIGIN`; it rejects missing or invalid configuration, only handles API routes, and returns sanitized Problem Details for unavailable or invalid upstream responses. Path segments allow only unreserved ASCII characters and do not allow percent encoding; encoded query values are forwarded unchanged. Spring remains responsible for API authorization.

The proxy currently supports the JSON API only. A future calendar export must use an endpoint-specific `text/calendar` allowlist with download headers and `no-store`, while retaining authentication and authorization. The proxy does not provide a generic HTML passthrough.

## Cloud deployment foundation

Cloudflare Pages, Render and Neon configuration is prepared in the repository. No provider accounts or services have been provisioned and no live deployment has been performed; deployment, public URLs, provider extension/TLS checks and cold-start/resource measurements are deferred by the owner to CCUK-009.

The backend `prod` profile requires `APP_PUBLIC_ORIGIN`, the canonical HTTPS NESO endpoint, and separate database credentials. A safe template is in `.env.backend.prod.example`. A startup guard validates the effective datasource settings before datasource beans are initialized: the PostgreSQL URL must contain exactly one unencoded `sslmode=verify-full` parameter, and custom driver properties, factories, hostname verifiers, and alternate Hikari JDBC URLs are rejected. The locked pgJDBC default SSL factory and hostname verifier provide certificate and host validation. The public origin is validated as an HTTPS origin. The application currently uses the same-origin Pages proxy, so CORS or origin enforcement is not enabled; using this value in a future security policy is deferred to CCUK-009.

### Point-in-time dependency and secret review

On 2026-11-26, npm audit reported no known advisories in the frontend lockfile after targeted dependency updates; an OSV.dev batch check reported none across the 162 Maven versions in `cleancharge-backend/gradle.lockfile`. GitHub returned no open Dependabot or secret-scanning alerts, and a pattern-only scan of 32 reachable commits found no common provider-token or private-key markers. Docker Scout 1.21.0 required a Docker account and could not scan the container base images; their OS-package CVE status remains unverified.

The prepared Render service uses the repository root as Docker context, disables automatic deployment and sets JVM, Hikari, Tomcat, graceful-shutdown and production-profile values. The production container runs as a non-root user. For current CI results, inspect the active pull request and its linked runs from the [CI workflow](.github/workflows/ci.yml); this README does not treat an older commit's results as evidence for the current branch.

## Deployment references

- [Cloudflare Pages Angular setup](https://developers.cloudflare.com/pages/framework-guides/deploy-an-angular-site/)
- [Cloudflare Pages Function routing](https://developers.cloudflare.com/pages/functions/routing/)
- [Render Blueprint reference](https://render.com/docs/blueprint-spec)
- [Carbon Intensity API terms and definitions](https://carbon-intensity.github.io/api-definitions/)
- [PostgreSQL JDBC TLS modes](https://jdbc.postgresql.org/documentation/use/)
