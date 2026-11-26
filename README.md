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

Cloudflare Pages, Render and Neon configuration is prepared in the repository. No provider accounts or services have been provisioned and no live deployment has been performed; deployment, public URLs, provider extension/TLS checks and cold-start/resource measurements are deferred by the owner to CCUK-009.

The backend `prod` profile requires `APP_PUBLIC_ORIGIN`, the canonical HTTPS NESO endpoint and a PostgreSQL JDBC URL using `sslmode=verify-full`; database credentials remain separate environment values. A safe template is in `.env.backend.prod.example`. The public origin is validated as an HTTPS origin. The application currently uses the same-origin Pages proxy, so CORS or origin enforcement is not enabled; using this value in a future security policy is deferred to CCUK-009.

The prepared Render service uses the repository root as Docker context, disables automatic deployment and sets JVM, Hikari, Tomcat, graceful-shutdown and production-profile values. The production container runs as a non-root user. For current CI results, inspect the active pull request and its linked runs from the [CI workflow](.github/workflows/ci.yml); this README does not treat an older commit's results as evidence for the current branch.

## Deployment references

- [Cloudflare Pages Angular setup](https://developers.cloudflare.com/pages/framework-guides/deploy-an-angular-site/)
- [Cloudflare Pages Function routing](https://developers.cloudflare.com/pages/functions/routing/)
- [Render Blueprint reference](https://render.com/docs/blueprint-spec)
- [Carbon Intensity API terms and definitions](https://carbon-intensity.github.io/api-definitions/)
- [PostgreSQL JDBC TLS modes](https://jdbc.postgresql.org/documentation/use/)
