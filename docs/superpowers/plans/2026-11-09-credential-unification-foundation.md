# Credential Unification Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task by task. Steps use checkbox syntax for tracking.

**Goal:** Deliver the shared credential foundation and the first three consumers in the approved four-batch design.

**Architecture:** Extend the existing vault and its lifecycle with explicit owner scopes. Register usage and execution policies through app adapters. File parse delivery, MCP and IM own their targets and credential references.

**Tech Stack:** Java 21, Spring Boot 4, MyBatis-Plus, PostgreSQL, Flyway, React and Ant Design.

**Spec:** [Approved credential unification design](../specs/2026-11-09-credential-consumer-unification-design.md)

## Global Constraints

- TENANT has App and tenant. APP has App and no tenant. GLOBAL has neither.
- GLOBAL material ownership and PLATFORM execution are separate. APP execution requires trusted nonnull source App and tenant.
- An unregistered SYSTEM actor has a null actor ID and a real execution reference.
- Existing delivered SQL and tenant AAD retain their bytes. New migration files are appended. Zero physical foreign keys.
- Secrets stay out of browser read APIs, task payloads, event bodies, logs and portable artifacts.
- Reuse registered consumer authority, owning transactions and exact target revisions. No default App or cross-owner fallback.
- Existing tenant OAuth and HTTP contracts stay valid. Immediate AsyncJob uses the existing 30-second recovery scan.
- Validate two Apps, two tenants and explicit platform cases. Separate controlled verification from live supplier acceptance.

## Review Focus

- Global rows and App shared rows with identical codes must never surface in another scope's query or decrypt context. Task 1 covers real PostgreSQL and AAD tamper checks.
- A registered PLATFORM execution must never substitute for a user session or an APP Job. Task 2 covers forged and mismatched use proofs.
- App and platform envelopes need scheduled cleanup under their own durable cursor and scope. Task 3 covers that and native HMAC validation.
- A user with only external-site account grants must reach and operate the site area. Task 4 covers menu, direct route and data calls.
- A staged source change or missing eligible revision must prevent cutover. Task 5 covers verified manifests, reentry and rollback.
- A replayed completion event or wrong tenant must not authorize signing. Task 6 covers exact subscription and generation.
- Rotation must not reuse MCP sessions or IM signatures with stale authority. Tasks 7 and 8 cover cross-tenant and stale-reference rejection.

### Task 1: Store and maintain explicit credential owners

**Files:** Modify `core/model/CredentialScope.java`, `core/service/CredentialSecurity.java`, `core/service/CredentialManagementService.java`, `adapter/crypto/KeyringCredentialCipher.java`, `adapter/persistence/mybatis/credential/{CredentialEntities,CredentialRecordEntity,CredentialVersionEntity,CredentialSecretEntity,CredentialActionEntity,MybatisCredentialRepository}.java`, `adapter/maintenance/{JdbcCredentialEnvelopeStore,JdbcCredentialRetentionScan}.java` in `backend/saasforge-modules/credential/src/main/java/io/saasforge/credential/`. Create `backend/saasforge-app/src/main/resources/db/migration/V20261109104216__credential_record_owner_scopes.sql`. Add scoped cases to the credential module's repository, crypto, management and maintenance tests. Update current full-schema assertions and current count docs for this one append, preserving historical targeted assertions.

**Interfaces:** `CredentialScope(MetadataScope ownerScope, Long appId, Long tenantId)` validates through `MetadataOwner`. Its existing two-ID constructor explicitly constructs TENANT. Static `app(Long appId)` and `global()` construct the two shared scopes. Existing record service and repository operations accept this complete scope. Existing binding/use/import rows remain tenant-only until Task 2 and the owned import batch wire their new columns.

- [x] Add a repository PostgreSQL case creating the same code in TENANT(1,1), TENANT(1,2), APP(1), APP(2) and GLOBAL. Assert each exact owner returns one distinct result and cannot lock or modify another owner's row. Add existing-v1 tenant AAD and shared wrong-owner decryption cases. Add management cases for ADMIN App manager, wrong App, non-ADMIN and platform SUPER_ADMIN.
- [x] Run the focused cases before production edits. Record the missing shared-scope contract failure. Complete the additive Flyway migration and entity/wrapper writes for record, version, secret and action. Backfill only the existing tenant ownership facts. Add exact shape CHECKs and partial indexes. Use scope-specific predicates and explicit inserts. Keep app and tenant columns nonnull for tenant OAuth and binding tables in this task.
- [x] Apply existing RBAC and session rules with scope-specific record permission names. APP requires ADMIN and trusted current App. GLOBAL requires ADMIN and SUPER_ADMIN. Reject shared OAuth2 material. Use original v1 AAD for tenant envelopes and explicit v2 scope with canonical present/absent IDs for new shared envelopes. Scope long-term rewrap and destruction queries while OAuth secret slots remain tenant-only. Ensure key retirement scans shared rows. Existing scheduled retention wiring gains shared targets in Task 2.
- [x] Run Java 21 `mvn -o -f backend/pom.xml -pl saasforge-modules/credential -am test '-Dtest=io.saasforge.credential.**' -Dsurefire.failIfNoSpecifiedTests=false`. Run app schema tests for the new migration and the historical tail. Verify PG constraints, scoped writes, audit provenance and preservation of delivered SQL bytes. Record actual counts and commit the task.

### Task 2: Register scoped bindings and execution proofs

**Files:** `CredentialBinding`, `CredentialUseContext`, `CredentialUseLog`, `BindCredentialCommand`, `CredentialBindingService`, `CredentialAccessService`, `MybatisCredentialBindingRepository`, their entities and the credential auto configuration. Add typed target and execution contracts in credential and an appended Flyway migration.

**Interfaces:** Support HTTPS, controlled loopback HTTP, JDBC, Broker and native Provider targets. Module registry owns normalization and execution proof. Tenant HTTP conveniences keep the existing URI contract. Shared bindings carry material owner, consumer owner, exact target, policy/binding generation and an optional fixed material version for revision-pinned consumers. Runtime receives real session, APP job or registered PLATFORM proof separately from material owner.

Define `CredentialTarget` with a kind and canonical identity. HTTPS uses the existing canonical origin. Loopback and native kinds use a non-secret canonical identity digest calculated by the owning adapter from its verified configuration. `CredentialUseContext` carries material owner, consumer owner, target, deadline and exact execution. Use a typed execution representation with APP SecurityContext and distinct PLATFORM execution reference. Keep the existing seven-argument tenant HTTP constructor and URI access through that constructor's actual request. A registered consumer must explicitly admit PLATFORM execution. A PLATFORM material use always records the actual platform tenant and a null source App. It uses `MetadataMaintenanceActor.system` with the verified source reference.

Persist target kind/identity, owner authorization policy revision and a safe security configuration identity beside the two owners. Backfill existing HTTPS origin and tenant owner facts without inventing a policy revision or digest. The active binding key and next generation are determined by consumer owner, consumer ID/type, purpose and target, including across changes of material owner. Keep a fixed-version pin in the binding. Within the credential root lock, block normal material rotation while an active pin requires the current version. Revocation is still available. Consumer detach must verify that the original revision is no longer eligible for new or outstanding execution.

For new typed associations, the registered port locks the real execution and owning resource before the root and binding. Compare the pre-lock snapshot with the locked binding and repeat authority and generation checks at dispatch. Keep existing HTTP/OAuth locking behavior through its current entry points. Material use and use-log facts carry their actual source independently of the chosen material and consumer owners. A registered resource use may authorize an operator without credential-management permissions. Preserve existing tenant HTTP admission rules. Keep the original historical import command on its explicit tenant staging adapter for the pre-typed binding schema. Verify the migration preserves old use-log columns and reestablishes the named immutable trigger after backfilling the new execution coordinates in the same transaction.

- [x] Prove denied fake PLATFORM use, wrong source/target/attempt and expired or stale use permit. Prove a fixed version cannot be replaced while pinned, then verify lawful detach and rotation. Test migration of current tenant bindings.
- [x] Extend existing authorization and lease code with typed targets and scoped execution. Extend binding and log SQL through a new migration. Record actual execution coordinates and scope independently of owner. Preserve existing HTTP/TLS binding validation, current OAuth tenant isolation, and disposition of expired secrets. Use owning-resource-first locks for new consumers and test the affected lock order.
- [x] Run the credential suite plus HTTP and external account context and authorization regression. Verify app assembly and commit.

### Task 3: Wire shared retention and native HMAC

**Files:** Credential retention scan, service, contributors and auto configuration; retention core scope and runtime coordinator; credential material model, validator, authentication scheme and signing version migration. Update affected scope validation and HTTP/OAuth admission tests.

**Interfaces:** Extend the existing retention coordinator to run a single explicit PLATFORM shard with its current Job, cursor and budget. Register `credential-app-secret-material` and `credential-platform-secret-material` as separate PLATFORM targets. App-shared cleanup derives the exact App from each durable candidate, including inactive Apps. Global cleanup uses explicit GLOBAL scope. Tenant cleanup keeps its current App-by-tenant contract. All three reject holds. New target scanning returns no secret values.

Native HMAC consumers use the existing SIGNING_KEY kind with a distinct `NATIVE_HMAC_SHA256` algorithm and authentication scheme. Decode bounded, nonempty Base64 key bytes at material validation. Each registered consumer checks its existing minimum/maximum length during binding and use. For example file parse accepts its existing 16-byte minimum and IM checks its 32–64-byte interval. Existing HTTP message signatures still require standard HMAC_SHA256 with the existing 32-byte minimum. An ordinary HTTP Profile cannot bind the native scheme or use a native key via a standard signature binding. OAuth private-key authentication accepts RSA/EC only.

- [x] RED two-App and GLOBAL cleanup with real ciphertext, scoped cursor and resume, APP-execution rejection and continued TENANT scanning. RED native HMAC codec, bounds, HTTP binding and OAuth rejection.
- [x] Reuse the existing retention job, cursor and lock discipline. Register the two shared targets and extend the signing constraints in an additive migration. Keep resource-specific key length checks in the corresponding consumer tasks.
- [x] Run credential and retention coverage, PostgreSQL and auto-configuration gates, and HTTP/OAuth focused compatibility. Commit.

### Task 4: Provide three management scopes and one console entry

**Files:** App credential web controllers, `CurrentCredentialUser`, permission migration and directory tests. Console `credentialsApi`, `CredentialManager`, `CredentialSelect`, `CredentialsPage`, external-site account workspace, pages/routes and `iam/console-menus.json`. Update console usage and role documentation.

**Interfaces:** Existing `/api/v1/credentials` stays tenant-scoped. `/api/v1/app-credentials` and `/api/v1/platform-credentials` expose scoped record reads and lifecycle actions with string IDs and CAS. Each action checks a real session and matching scope permission. One console route chooses a visible area by role and current console area. Show App management only in an ADMIN tenant and platform management only with SUPER_ADMIN. Retain the external-site area in runtime center and platform config when the site read permission is present. A site-only operator can enter and verify existing accounts without gaining credential read or material use. Update the redirect and tenant landing tests that currently select the removed standalone route.

- [x] RED API tests for allowed App/Platform operations and rejected tenant/cross-App/API-Key routes. RED console tests for account-only, credential-only, App and platform roles, tab navigation and authorized deep links.
- [x] Wire controllers through current owner maintenance services and shared API/feature components. Reuse the existing external account actions and the credential chooser. Move the standalone account UI to the workspace. Preserve permissions without adding role grants.
- [x] Run App context/WebMvc checks and focused console tests. Run lint, typecheck and design checks. Verify browser sessions for the four roles on the isolated fixture. Commit.

### Task 5: Establish the owned cutover protocol

**Files:** app `credential/upgrade` and the existing CLI wrapper. Add a dedicated consumer-adoption command, registered source adapters, scope-aware import facts and a platform technical cutover process. Keep the shipped historical command bound to its original stage schema. Append migration and update the upgrade operations document.

**Interfaces:** Each adapter returns exact eligible source coordinates, reads its authorized material for an explicit source, prepares its immutable consumer binding, and verifies live/quiescent ownership. The runner supports preflight, stage, import, verify and cutover. Its durable batch gate and import entries carry manifest identity, source revisions, target scope, authorized bindings, actual execution references and verification state.

- [x] RED PostgreSQL tests for authorized scope, reentry, source mutation after verification, concurrent cutover, rollback and a still-eligible revision missing material. Run controlled import using synthetic material. Prove a forged phase or missing maintenance proof cannot create a credential.
- [x] Implement the explicit offline command and fixed migration boundaries. Verify source material in the process and record only allowed proof, without storing a plain secret digest. Use a platform process identity with no source App to coordinate; persist the actual owner on every imported credential. Each consumer defines its own eligible revision checks and startup gate.
- [x] GREEN migration from existing complete schema and new schema, invalid stage and dry-run disclosure tests. Document deploy ordering and historical tool isolation. Commit.

### Task 6: Manage file parse completion delivery credentials

**Files:** file-parsing delivery subscription registry, application service, job payload and handler, app credential bridge and scoped configuration endpoint. Add immutable subscription identity and CAS storage in a tail migration. Add source and acceptance tests.

**Interfaces:** Tenant subscription ID/code/version, target, event kinds and generation identify a registered HMAC binding. Stable event ID and original wire signature remain the protocol. Bounded subscriber-authorized loopback HTTP is explicit. Existing static definitions import idempotently by App/tenant/code.

- [x] RED signature fixture with synthetic HMAC, wrong tenant and changed subscription generation. Prove a prior delivery's payload cannot authenticate a different subscription or target.
- [x] Register maintained subscriptions and bridge real Job owner to a managed HMAC lease. Freeze ID/version/generation in newly accepted tasks. Add the source manifest and drain checks for earlier delivery jobs.
- [x] Run PostgreSQL persistence and signed receiver tests, including authorized loopback and controlled HTTPS. Verify no secrets in jobs or response bodies. Commit.

### Task 7: Use managed credentials for Agent MCP

**Files:** `AgentMcpCredentialResolver`, app MCP connector/assembly, connection write contracts and session/Skill provenance checks. Owner-side update API and migration reader handle old secretRefs.

**Interfaces:** A registered connection binds API Key or Bearer per authorized header, exact endpoint and configuration revision. Activation, session and Skill materialization see credential identity changes.

- [x] RED tests for a two-App endpoint/header collision, nonmatching binding, rotated or revoked session proof and authenticated MCP request.
- [x] Resolve headers through a credential lease and real connection/run authority. Migrate explicit legacy grants and safe header conventions. Keep secrets out of Skill and portable artifacts.
- [x] Run controlled MCP connector, current runtime, publication and environment import regressions. Commit.

### Task 8: Use managed credentials for IM HTTP channels

**Files:** IM channel write/query contracts and application app bridge, including `EnvironmentImSecretResolver`, signed delivery and inbound proof verification. Scope-specific import and channel tests.

**Interfaces:** Distinct authorized HMAC purposes for ingress verification and outbound signing. Exact persisted channel scope, destination, proof identity and binding generation constrain material use.

- [x] RED outbound wire-signature and inbound proof tests for wrong source App, destination, stale generation and replay.
- [x] Bind through channel management and invoke the adapter with the real channel/attempt. Validate anonymous inbound signatures using the registered channel authority, then continue existing inbound processing.
- [x] Run IM flow, authorization, retry and migration tests. Commit.

## Following batches

Write the detailed plans for the next batches against the verified interfaces before editing their consumers. Batch 2 delivers SMTP, wrapped SMS, DingTalk, OpenAI-compatible AI, HTTP OCR, cross-environment release and Workflow HTTP. Batch 3 delivers external JDBC, the three Broker adapters, Sandbox, object storage and managed function control plane. Batch 4 delivers the four native OCR providers, native SMS, WeChat Pay and eSign. Use a per-module durable cutover gate and exact legacy revision mappings as specified. Complete scoped tests at each batch, then the full supported repository gates and a consolidated acceptance report with actual external test coverage.
