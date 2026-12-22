# Exchange Multi-database Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Add complete MySQL and ClickHouse read-only Exchange data sources with shared JDBC governance and PostgreSQL regressions.

**Architecture:** Extract the existing PostgreSQL lifecycle and JDBC mechanics into shared adapters. A database strategy registry supplies connection, transaction, metadata and parameter differences; SQL AST validation keeps the same security boundary with database-specific guards.

**Tech Stack:** Java 21, Spring Boot 4, JDBC/HikariCP, JSQLParser 5.2, PostgreSQL, MySQL Connector/J, ClickHouse JDBC V2, React/TypeScript, JUnit/Testcontainers and Vitest.

**Spec:** [Approved design](../specs/2026-11-05-exchange-multi-database-design.md)

## Global Constraints

- Database codes: POSTGRESQL, MYSQL, CLICKHOUSE. MySQL 8.0+, ClickHouse HTTP(S) JDBC V2.
- MySQL/ClickHouse support SQL_GUARD; reject DATABASE_POLICY and TENANT_DEDICATED. Preserve PostgreSQL contracts.
- Existing App/tenant authorization, credential AAD, frozen versions/digests, grants, revocation and bounded pools remain authoritative.
- Append migration only; no physical foreign keys, baseline changes, new audit actors, pushes, merges, restarts or deployment.
- Internal IDs remain Long / bigint and API decimal strings; preserve exact numeric results.
- User approved direct implementation on 2026-11-05; execute inline without another plan-approval gate.

## Review Focus

1. A frozen configuration whose URL scheme differs from its immutable database type must fail before connecting (Task 1).
2. Empty or repeated trusted department arrays, including user attempts to provide reserved names, must never broaden query results (Task 2).
3. ClickHouse settings/table functions and MySQL executable comments must not escape read-only or resource rules (Task 2).
4. Inference and streaming must preserve UInt64/Decimal/null values and fail clearly on unsupported complex types (Task 2/4).
5. Switching database or session during an in-flight test/inference must discard stale results and preserve entered credentials (Task 3).

### Task 1: Shared connections and database strategies

**Files:**
- Create domain/datasource/ExchangeDatabaseType.java and adapter/datasource/jdbc strategy classes in saasforge-data-exchange.
- Extract PostgresConnectionPropertiesResolver, resolved properties, connection factory/tester/opener/preparation and pool classes into adapter/datasource/jdbc with Jdbc names.
- Modify DataExchangeProperties.Source, ExchangeDataSourceVersion, data-source auto-configuration and all production/test consumers of renamed implementations.
- Append saasforge-app Flyway database-type constraint migration.
- Test JdbcConnectionPropertiesResolverTest, JdbcDatabaseStrategiesTest and existing bound-connection/pool/auto-configuration tests.

**Interfaces:** Shared resolver retains resolve(version, SecretContext), resolveBound(version, SecretContext, revision) and DataSourceConfigurationSnapshotPort. Connection factory retains ordinary/bound leases. JdbcDatabaseStrategies.require(String databaseType) returns JdbcDatabaseStrategy; a resolved configuration carries the strategy selected from its immutable version.

- [x] Add failing tests: MYSQL and CLICKHOUSE encrypted/config-ref connection URLs resolve; wrong config type, invalid SSL, non-PG current source and frozen scheme mismatches fail.
- [x] Run resolver tests; observe rejection of new database types before implementation.
- [x] Extract shared classes and implement explicit strategy selection, per-driver URL/TLS/properties, bounded open and pool setup. Keep PG snapshots byte-compatible.
- [x] Add domain type/isolation validation and append CHECK migration; update auto-configuration by parameter injection and add context assertions.
- [x] Run connection, bound configuration, domain, crypto and auto-configuration suites; expected zero failures.

### Task 2: Shared SQL validation, execution and inference

**Files:** Extract adapter/sql/postgresql classes into adapter/sql/jdbc (JdbcSqlSafetyValidator, JdbcSqlGuardValidator, JdbcSqlQueryExecutor, JdbcSqlOutputSchemaInferer, JdbcDataScopeBinder, SqlFromItemTraversal, SqlOutputContract, NamedParameterSql). Retain PostgreSQL-only session context in its adapter. Update DataExchangeRuntimeAutoConfiguration and all consumers/tests.

**Interfaces:** Existing SqlSafetyValidator, SqlQueryExecutor, SqlOutputSchemaInferer, BoundSqlOutputSchemaInferer and PreparedSqlOutputSchemaInferer ports remain. Database strategy supplies begin/configure/complete/rollback read-only query, metadata probe and driver properties. NamedParameterSql compiles trusted collections into value-bound placeholders for MYSQL/CLICKHOUSE; PG array semantics stay unchanged.

- [x] Add failing cross-database tests: IN department guards and empty arrays; deny MySQL executable comments/variables/OUTFILE, ClickHouse SETTINGS/FORMAT/network table functions even if names appear in resource policy.
- [x] Run focused SQL tests and verify failures before implementing differences.
- [x] Extract common AST/output/parameter workflow; parameterize guard grammar and retain strict relation occurrence validation.
- [x] Implement per-database transaction/budget/cancellation and metadata behavior, exact scalar conversions and stable errors for unsupported values.
- [x] Run all original PostgreSQL SQL tests plus new database cases; expected zero failures and no removed security assertions.

### Task 3: Frontend database authoring

**Files:** Modify shared/api/dataExchangeApi.ts and pages/bi-data-exchange/BiDataExchangePage.tsx; create features/bi/data-exchange/databaseTypes.ts and tests; extend page interaction/API tests.

**Interfaces:** ExchangeDatabaseType = 'POSTGRESQL' | 'MYSQL' | 'CLICKHOUSE'; shared feature helpers provide label/default port/TLS/isolation options and SQL department predicate text. Existing API endpoint signatures remain.

- [x] Add failing tests for strict type parsing, MYSQL/CLICKHOUSE payload preservation, selecting type/default port/TLS and rejecting stale test results.
- [x] Run relevant Vitest tests to observe failures.
- [x] Add typed database selector and feature helpers, preserve dirty/submission/session guards, invalidate prior connection test on configuration changes, display database-specific Query help.
- [x] Run relevant tests and admin-web lint/typecheck/test/build plus design checks; expected zero new failures.

### Task 4: Real databases, application assembly and delivery

**Files:** Add JdbcMultiDatabaseIntegrationTest under saasforge-data-exchange tests and application context smoke coverage; extend fixed-binding and installation validation tests; update foundation/data-exchange/implementation-contract.md, environment configuration documentation, docs index and an actual verification report.

**Interfaces:** Tests exercise public common adapters/ports from Tasks 1–2 and real bounded JDBC leases; UI uses Task 3 contracts. Fix fixtures contain only controlled test credentials and real scoped source/version identities.

- [x] Run fixed MySQL 8.4 and ClickHouse LTS Testcontainers with dynamically mapped ports, test SELECT-only users and real schema/rows; never modify existing services.
- [x] Verify both credential modes, exact-bound configuration, two Apps/two tenants, schema metadata, empty department scopes, preview/export/max rows/timeouts, UInt64/Decimal/null values and failure cleanup.
- [x] Verify full Flyway chain including new CHECK and zero physical foreign keys; preserve baseline hashes.
- [x] Run Java 21 full backend clean test and frontend required commands, recording actual totals/skips/errors and browser validation scope. Full backend: 14,216 tests / 25 stale migration-expectation failures / 4 unrelated live skips; corrected affected suites: 63 passed; post-full real database/export: 19 passed. See verification report; this is not a claim of a second full clean pass.
- [x] Perform fresh whole-change review, fix material findings with regression tests, rerun affected checks and record final evidence.
- [x] Deliver local branch/worktree and concise results; user-owned file-parsing edit remains untouched. Branch: `codex/exchange-multi-database`; evidence: verification report（历史资料已从开源副本移除）.
