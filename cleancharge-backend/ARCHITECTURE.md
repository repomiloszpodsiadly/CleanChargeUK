# Backend architecture

The backend is organized by feature: `energy`, `planner`, and `geography`, with technical configuration in `shared`. The Carbon Intensity adapter maps upstream response DTOs to immutable `GenerationSlot` domain values. Application services use the `EnergyDataPort`; HTTP response mapping stays in each feature's API layer.

Business dates and the injected `Clock` use `Europe/London`. Services do not read system time directly, so their time-dependent behavior can be tested with a fixed clock.

The read endpoints are available under `/api/v1`. Existing `/api` paths remain as temporary compatibility routes until the frontend migrates in P05. Public access is limited to those GET routes and Actuator health probes; CSRF remains enabled and other operations are denied. Errors use RFC 9457 Problem Details with an application error code and request trace ID. Actuator exposes health only.

Carbon API connection and response timeouts are configurable and validated at startup. The client does not retry failed requests, which keeps dependency failure bounded and visible.

## Database foundation

Flyway owns schema changes. Its first migration creates and documents the `cleancharge` schema without adding placeholder business tables; Hibernate validates mappings and does not modify the schema. PostgreSQL timestamps use UTC, while application-facing calendar dates use the UK business clock.

Cloud SQL for PostgreSQL 16 supports `btree_gist`. CCUK-005 can introduce that extension with the reservation exclusion constraint when needed. If a target database cannot install the extension, reservation conflicts must be prevented with transaction-level locking and a database uniqueness strategy instead.

## Current charging-window limitations

The shared planner currently preserves the legacy calculation: it assumes two intervals per hour, treats returned intervals as equally spaced, and selects a window from the supplied slot starts. It does not detect gaps or overlaps, prove forecast coverage for the whole window, or account for DST-specific window semantics. These correctness changes are reserved for CCUK-003; this refactor keeps the existing behavior and regression coverage.
