# Middleware — planned

Java 21 / Spring Boot service with PostgreSQL. It will own immutable submissions, owner-scoped reads, authenticated worker claims, leases, expiry, immutable report acceptance and completion. It never executes code.

No application, database migration, API or authentication is implemented in this folder yet. The first worker increment runs locally without middleware. Do not create a live database until the dedicated migration and isolated verification are ready.
