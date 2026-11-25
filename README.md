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

`node scripts/ci/compose-smoke.mjs` from the repository root builds and exercises an isolated disposable stack with a deterministic Carbon Intensity stub. It checks frontend root, deep links and health, Cloudflare Pages route/header files in the built output, and API success and Problem Details errors through the local Nginx proxy.

## Current API

- `GET /api/v1/energy/regions` returns the Carbon Intensity region catalog.
- `GET /api/v1/energy/daily` returns the current mix and daily summaries; optional `regionId` selects a region.
- `GET /api/v1/planner/optimal-window?hours=1..6` returns the best supported charging window; optional `regionId` selects a region.

Energy data is provided by the [Carbon Intensity API from NESO](https://carbon-intensity.github.io/api-definitions/) under CC BY 4.0; the application links this attribution in its footer.

Responses with missing or invalid upstream data are reported as unavailable rather than presented as successful forecasts. The planner uses a 48-hour upstream horizon. Regional calendars, reservations, vehicle scheduling, and forecast batching/cache work belong to later tracks.

## Architecture and data

The backend keeps API, application, domain, and provider-adapter code separate. It normalizes the external provider's half-hour intervals before daily summaries and planner calculations. PostgreSQL is used for the Flyway-managed `cleancharge` schema; there are no reservation tables in this track. Readiness reflects application startup and completed startup migrations; liveness does not call the database. `/actuator/health` hides component detail.

All app API requests use relative `/api/...` URLs. Locally, Nginx proxies them to Spring. The Cloudflare Pages Function proxies the same prefix to one fixed HTTPS `BACKEND_ORIGIN`; it rejects missing or invalid configuration, only handles API routes, and returns sanitized Problem Details for unavailable or invalid upstream responses. Spring remains responsible for API authorization.

## Cloud deployment foundation

The deployment target is Cloudflare Pages for the frontend, Render Free Docker Web Service for the API, and Neon Free PostgreSQL. Provider setup is manual and requires an owner account. Use Cloudflare project root `cleancharge-frontend`, production branch `master`, Node 26.13.1 from `.nvmrc`, output `dist/cleancharge-frontend/browser`, and build command `npm install --global npm@12.2.3 && npm ci && npm run build`. Set `SKIP_DEPENDENCY_INSTALL=1` so the pinned install is used. Set `BACKEND_ORIGIN` only in Cloudflare's production environment; do not provide it to previews unless a separate safe backend exists. The Pages Function returns 503 when the origin is unset.

`render.yaml` defines a Free Frankfurt Docker service with the repository root as Docker context and automatic deployment disabled. Configure Render with a Neon **direct**, not pooled, JDBC URL of the form `jdbc:postgresql://<direct-host>/<database>?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory`, plus the database user and password as dashboard environment values. Keep credentials out of the repository. Flyway runs at application startup. Before relying on reservation constraints in a later track, check `pg_available_extensions` for `btree_gist` and test `CREATE EXTENSION IF NOT EXISTS btree_gist` on the selected project; if it is unavailable, use the documented transaction-locking alternative.

As documented on 25 November 2026, Cloudflare Pages Free allows 500 builds per month, up to 20,000 files and 25 MiB per file; Workers Free allows 100,000 requests per day and 10 ms CPU per HTTP request, with network wait excluded from CPU time. Render Free provides 512 MB RAM and 0.1 CPU, 750 instance hours per workspace monthly, and sleeps after 15 minutes without inbound traffic; waking takes about a minute. Neon Free provides 100 projects with 1 GB storage each, 100 CU-hours per project monthly, up to 2 CU and 5 GB public network transfer per project; compute scales to zero after 5 minutes. The Pages Function handles only `/api/*`, bounds request/response bodies, and allows up to 90 seconds for a cold backend response; the UI gives that request 95 seconds before offering a retry. These are provider limits, not measurements of this application.

The implementation at commit `bf0ae27b5cf3ed8cbb07ddcb312bc94b8d796122` passed all three GitHub Actions jobs on both the push and pull request workflows on 25 November 2026 ([push run](https://github.com/repomiloszpodsiadly/CleanChargeUK/actions/runs/45561445848), [pull request run](https://github.com/repomiloszpodsiadly/CleanChargeUK/actions/runs/45561447375)). No provider account setup or live deployment has been performed in this workspace. Deployed URLs, cold-start behavior, and live memory/CPU measurements must still be supplied by an authorized owner before the cloud gate can pass. This is suitable for a demonstration, not a production availability claim.

## Deployment references

- [Cloudflare Pages Angular setup](https://developers.cloudflare.com/pages/framework-guides/deploy-an-angular-site/)
- [Cloudflare Pages Function routing](https://developers.cloudflare.com/pages/functions/routing/)
- [Cloudflare Pages limits](https://developers.cloudflare.com/pages/platform/limits/)
- [Cloudflare Workers limits](https://developers.cloudflare.com/workers/platform/limits/)
- [Render Free service limits](https://render.com/docs/free)
- [Render Blueprint reference](https://render.com/docs/blueprint-spec)
- [Neon Free plan quotas](https://github.com/neondatabase/website/blob/main/content/faqs/free-plan-limits-and-quotas.md)
- [Neon Free plan update](https://neon.com/blog/neon-free-plan-1-gb-per-project)
- [Carbon Intensity API terms and definitions](https://carbon-intensity.github.io/api-definitions/)
- [PostgreSQL JDBC TLS modes](https://jdbc.postgresql.org/documentation/use/)
