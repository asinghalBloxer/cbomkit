# AGENTS.md

Guidance for agents working in this repository.

## What this is

CBOMkit generates, stores and compliance-checks **CBOMs** (Cryptography Bills of Materials, CycloneDX). It is a single **backend** (`src/`): a Quarkus 3 / Java 21 REST API that stores all data as YAML files. There is no UI and no database. The project runs local-only: see the git host allow-list below.

The `com.ibm:sonar-cryptography-lib` dependency provides standalone indexing and scanning for Java, Python, and C#. This repo orchestrates clone → index → scan → persist → serve. The `GO` enum value remains available for historical scan results.

## Build prerequisite

`com.ibm:sonar-cryptography-lib` is hosted on **GitHub Packages**, so Maven needs a `~/.m2/settings.xml` with a `github` server entry (username + PAT with `read:packages`) to download it. Check that entry first if dependency resolution fails.

## Commands

```shell
# backend
./mvnw quarkus:dev                       # dev mode, port 8081 (data in ~/.cbomkit/data)
./mvnw clean package                     # build (runs spotless+checkstyle+tests)
./mvnw test                              # tests only
./mvnw test -Dtest=GitServiceTest        # single test class
./mvnw test -Dtest=GitServiceTest#method # single test method
./mvnw spotless:apply                    # format + insert license headers
./mvnw spotless:check
./mvnw checkstyle:check

# environments (docker compose; ENGINE=podman also works)
make build-backend-image  # build cbomkit:local
make run                  # backend on 127.0.0.1:8081
make ext-compliance       # backend + OPA container serving opa/*.rego
```

Tests are `@QuarkusTest`s that write YAML to `target/test-data`; no database is needed. Tests must not use the network: only `file://` git URLs are cloned.

`VERSION` defaults to `local` (no GitHub lookup); compose uses locally built images and never pulls.

## Formatting is enforced at build time

The spotless plugin binds `apply` (not `check`) to the `validate` phase, and checkstyle binds `check` there too. Any `./mvnw` invocation will silently reformat your Java sources (google-java-format, **AOSP style**, 4-space indent) and inject the Apache/PQCA license header. New `.java` files without the header are fixed automatically; don't hand-write it.

## Architecture

Layered DDD + CQRS, built on the `app.bootstrap.core` library (`AggregateRoot`, `Repository`, `ICommandBus`, `ProcessManager`, `IProjector`, `DomainEventHandler`).

```
presentation/  JAX-RS resources  (com.ibm.presentation.api.v1)
usecases/      commands, queries, handlers, sagas, services
domain/        aggregates, value objects, domain events — no framework deps
infrastructure/ buses, YAML repositories, projectors, compliance services, config
```

**ArchUnit enforces domain isolation** (`src/test/java/com/ibm/architecture/DomainTest.java`). `com.ibm.domain` may only depend on an explicit allowlist (`java..`, `app.bootstrap.core.ddd..`, `jakarta.annotation/inject`, `org.cyclonedx.model..`, `com.github.packageurl..`, `org.pqca.scanning..`). Adding any other import to a domain class breaks the build — either move the code to `usecases`/`infrastructure` or deliberately extend the allowlist.

Command and query handlers live under `commands/handler` and `queries/handler` in their respective use case packages. Scan orchestration lives in `usecases/scanning/saga`.

### Scan flow (the core of the system)

1. `ScanningResource` (POST `/api/v1/scan`) creates a `ScanId`, instantiates a **per-scan** `ScanProcessManager`, and registers it on the `CommandBus` for the scan's command types.
2. `RequestScanCommandHandler` builds the `Scan` aggregate, which emits `ScanRequestedEvent` (git URL) or `PurlScanRequestedEvent` (PURL).
3. `ScanEventHandler` turns those domain events into the first command (`CloneGitRepositoryCommand` / `ResolvePurlCommand`).
4. `ScanProcessManager` is the saga: resolve PURL → clone (JGit) → identify package folder → index modules → scan, sending the next command to itself via the bus after each step and persisting aggregate state in between. Every handler starts with `if (this.scanId != command.id()) return;` because *all* registered process managers see every command. On failure it dispatches an `ERROR` progress message and calls `compensate`.
5. `ScanFinishedEvent` → `CBOMProjector` writes the read model.

Each scan registers its process manager on the shared `CommandBus`, which dispatches commands asynchronously. The `DomainEventBus` processes events in order for each scan and can dispatch events from different scans concurrently. The buses live in `infrastructure/shared/cqrs`.

### Persistence: YAML files

All data lives under `cbomkit.data-dir` (`CBOMKIT_DATA_DIR`, default `~/.cbomkit/data`), written atomically by `YamlStore` (`infrastructure/shared/persistence`).

- `ScanRepository` in `infrastructure/scanning` saves each `Scan` snapshot as `scans/<scan-id>.yaml` and publishes in-memory domain events after the write.
- `CBOMFiles` in `infrastructure/database` stores the CBOM read model as `cboms/<project-identifier-slug>-<hash>.yaml`, one file per `projectIdentifier` (for example, `pkg:github/keycloak/keycloak@<commit>`); a newer CBOM replaces the older one. `CBOMReadRepository` and `CBOMProjectionStore` use it. Queries parse every file (see the `ponytail:` note).

### Compliance

`Configuration.getComplianceService()` picks the implementation once and caches it statically: if `cbomkit.ext-policies.opa-api-base` (`CBOMKIT_OPA_API_BASE`) is set **and** reachable, it uses `OPAComplianceService`, otherwise it falls back to the built-in `BasicQuantumSafeComplianceService` (OID/name whitelists). Because the choice is cached in a static field, changing the env var requires a restart.

OPA policies live in `opa/*.rego`, package `policies`, rules named `<policy_name>.findings contains finding if ...`, where `<policy_name>` must equal the `policyIdentifier` API clients send (default `quantum_safe`). Each finding needs `bom-ref`, `result` (`quantum-safe|quantum-vulnerable|na|unknown`) and `rule`; a malformed finding makes CBOMkit fall back to the internal service. See README for the full contract.

### API surface

`/api` (status), `/api/v1/scan` (POST), `/api/v1/cbom/last/{limit}`, `/api/v1/cbom/{projectIdentifier}` (GET/POST/DELETE), `/api/v1/compliance/check` (GET by project identifier, POST with a CBOM body). `openapi.yaml`/`openapi.json` at the repo root are generated by SmallRye (`quarkus.smallrye-openapi.store-schema-directory=./`) — regenerate rather than hand-edit.

## Configuration

Everything is env-driven through `src/main/resources/application.properties`: `CBOMKIT_PORT`, `CBOMKIT_HOST` (bind address, default loopback), `CBOMKIT_DATA_DIR`, `CBOMKIT_ALLOWED_GIT_HOSTS` (hosts a scan may clone from; `file://` always allowed), `CBOMKIT_CLONEDIR` (temp clone dir, defaults to `~/.cbomkit`), `CBOMKIT_JAVA_JAR_DIR` (BouncyCastle jars in `src/main/resources/java/scan/`, used to resolve Java crypto symbols), `CBOMKIT_OPA_API_BASE`.

## Conventions worth matching

- `jakarta.annotation.Nonnull` / `Nullable` on essentially every field, parameter and return — the codebase treats these as mandatory documentation.
- Java 21 pattern-matching `switch` over sealed-ish command/event hierarchies in handlers; `default -> { // nothing }`.
- Domain errors are dedicated exception classes under `domain/scanning/errors` and `usecases/*/errors`, not generic exceptions.
- `final class` + constructor injection (no field `@Inject`).
- Git credentials (PAT or user/password) are passed through commands to JGit and never logged or persisted; clones are deleted after the scan.
