# Credential Unification Native Connections Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task by task.

**Goal:** Deliver managed credentials for external JDBC, all three Brokers, Sandbox, managed function control/data plane and MinIO/COS.

**Architecture:** Module revisions own the target. Scope and registered execution policy authorize a bounded lease at each operation's network boundary. Revision-pinned clients and durable jobs retain their original connection identity.

**Spec:** [Approved credential unification design](../specs/2026-11-09-credential-consumer-unification-design.md)

## Global Constraints

- Adopt the earlier batch's explicit owner, typed target, lease and controlled migration contracts.
- The material owner, consumer revision and actual execution origin are independent facts. APP executions carry trusted source App and tenant. PLATFORM operations use explicit proof and a null source App.
- Store immutable revision associations separately from delivered immutable content. Verify all still-executable references before cutover, including pins on noncurrent revisions.
- Revalidate durable authority before admitting new operations. Close stale native client generations through existing lifecycle and recovery.
- Preserve provider contracts, startup bootstrap and audit identities. Credentials and short-lived session material have different lifecycle owners.

## Review Focus

- A JDBC connection borrowed just before revocation must reject its first new statement. Task 2 controls that race.
- MQ replay must keep the original fixed target and never select a replacement. Tasks 3 and 4 prove this on native Brokers, including GLOBAL connection authorization.
- Existing Sandbox instances must read back against their original binding. Tasks 5 and 6 use persisted instance/fence identity.
- An object key cannot authorize a write or deletion. Task 7 tests actual file/intent provenance and unknown remote effects.
- Migration must detect missing older eligible revisions rather than merely importing current configurations. Task 8 checks each module's source enumeration and cutover.

### Task 1: Type native provider material and protocol targets

**Files:** credential material/kind, codec, validator, authentication schemes, material forms and scope migration. Update existing owner registration tests.

**Interfaces:** `CLOUD_ACCESS_KEY` carries vendor ALIYUN, TENCENT, VOLCENGINE or HUAWEI, access ID, secret key and optional paired session token and trusted expiry. Preserve AWS material for AWS/S3 SigV4. RocketMQ ACL key pair has a separate RocketMQ scheme and exact native target. Native consumer identities bind to one protocol, version, endpoint set and use purpose.

- [x] RED codec/expiry/owner tests for exact vendor, missing token expiry, wrong native protocol and disclosure.
- [x] Extend existing material lifecycle and selectors. Use current protocol factories with typed inputs. Append only required constraints.
- [x] GREEN credential module and App assembly tests. Commit.

### Task 2: External JDBC revision binding and query admission

**Files:** data-exchange `DataSourceApplicationService`, `DataSourceConfigurationRevisionService`, `QueryVersionBindingService`, `JdbcConnectionPropertiesResolver`, JDBC connection factories/tester and `JdbcSqlQueryExecutor`/`JdbcSqlOutputSchemaInferer`. App data source controller/assembly and console Exchange workspace.

**Interfaces:** PostgreSQL/MySQL/ClickHouse identity includes exact host, port, database, TLS configuration and immutable config revision. APP and TENANT are separate. Keep the special main-database `sources.current` bootstrap path. Capture every named source and ENCRYPTED_DB/frozen revision via its original source context. Record only references in portable artifacts.

- [x] RED real PG scope and fixed revision tests, three database connection cases, and a revoked connection between acquire and SQL dispatch. Check probe, query, infer, preparation and streaming export authorization.
- [x] Replace native material reads at the four owning paths, including bound and preparation factories. Authorize pooling/borrowing and actual SQL dispatch against current persisted credential generation. Keep original config digest and query history. Add exact import associations.
- [x] GREEN `JdbcMultiDatabaseIntegrationTest`, `DataSourceConfigurationRevisionRepositoryPostgresTest`, `DataExchangeDataSourceAutoConfigurationTest`, app `DataSourceWebMvcTest` and real PG connection smoke. Commit.

### Task 3: Shared Broker lifecycle and Kafka

**Files:** messaging `MessagingConnectionService`, `MessagingConfigurationInspectionService`, `PersistentMessagingConnectionAccessResolver`, `MessagingClientRegistry`, `MessagingSubscriptionCoordinator`, BrokerClientFactory and Kafka factory. App registry and connection controller, `MessagingEditor.tsx`.

**Interfaces:** Broker connection material uses APP/GLOBAL exact revision and protocol. Manager and probe use authorized session. Cross-tenant subscription startup uses trusted PLATFORM node and subscription facts. Producer sends and accepted frames use real APP origins. Existing GLOBAL connection exceptions use `SystemMessageTargetCatalog`.

- [x] RED tests for split-node cache revocation, rollback, wrong credentials, stale revision, two-App and GLOBAL binding. Use actual Kafka authentication.
- [x] Implement shared connection access with bounded material leases and exact metadata snapshots. Adapt all factory signatures for compilation, preserving behavior. Verify Kafka PLAIN/SCRAM and TLS. Keep old pinned connection revision on queued job and Outbox. Process allowed old generation and safe shutdown by instance/generation.
- [x] GREEN connection/registry/coordinator/Job pin tests, real Kafka authentication and application context smoke. Commit.

### Task 4: RocketMQ and RabbitMQ native protocol completion

**Files:** `RocketMqBrokerClientFactory`, `RabbitBrokerClientFactory`, `RabbitTopologyVerifier`, protocol tests and app provider registrations.

**Interfaces:** RocketMQ ACL uses typed key pair and its existing supported mode. RabbitMQ AMQP username/password binds exact vhost and TLS target. The optional Rabbit management HTTP request has a separate read-only endpoint purpose.

- [x] RED real RocketMQ ACL and Rabbit auth wire checks. Deny wrong protocol, wrong vhost/management URI and revoke in another node without notification. Preserve publisher confirm, passive topology and deduplication.
- [x] Use Task 3's owning protocol leases in each factory. Import old encrypted connection revisions using their exact cipher/AAD. Preserve historical target and source snapshot.
- [x] GREEN native RocketMQ, Rabbit end-to-end and Kafka/RocketMQ four-cluster tests. Record the separate Rabbit coverage. Commit.

### Task 5: E2B and OpenSandbox

**Files:** `SandboxProviderCredentialPort`, `SandboxProviderBindingPreparationService`, `SandboxOperationAsyncJobHandler`, E2B and OpenSandbox binding codecs/adapters, app Sandbox configuration.

**Interfaces:** Exact APP/GLOBAL route revision and native endpoint, template, instance, current operation/fence and original Job identify use. Readiness probe uses the actual manager. Instance session tokens keep the existing short-term session material owner.

- [x] RED wrong target/instance/fence, credential revoke and original UNKNOWN readback. Keep OpenSandbox loopback NONE and exact API-key mode.
- [x] Resolve native control credentials from pinned instance binding, pass them in existing scoped SDK callback and preserve protocol/session affinity. Import current and eligible older route references with explicit proof.
- [x] GREEN provider adapter, persistence, control-plane probe and effect recovery tests. Record actual Sandbox runtime and opt-in provider results separately. Commit.

### Task 6: Managed function control and data plane

**Files:** `ConfiguredManagedFunctionControlPlaneProfileResolver`, `ResolvedAliyunFcSessionApiFactory`, `AliyunFcSessionController`, `CloudFunctionProviderBindingCodec`, `ManagedFunctionSandboxRuntimeTransport` and owned route management.

**Interfaces:** Register control profile revision and exact cloud account, region, function and qualifier. Bind typed ALIYUN key to control. Bind independent runtime Bearer to the fixed direct HTTP target. Actual instance operation, Job and fence authorize use. Preserve unsupported vendor behavior for unwired Session controllers.

- [x] RED account/region/function/qualifier mismatch, wrong scope/use, STS expiry, profile rotation and old instance UNKNOWN recovery.
- [x] Extend owned profile/revision resolution and authority passed through current factory. Restore both control and data target snapshots from actual instance before dispatch. Import old approved profile and runtime environment references.
- [x] GREEN Aliyun session, route consistency PostgreSQL and cloud function Sandbox contract tests. Commit.

### Task 7: Object storage and file ownership

**Files:** `ObjectStoragePort`, `FileApplicationService`, `InternalArtifactApplicationService`, `TemporaryFileLifecycleApplicationService`, file retention/deletion contributor, `FileStorageAutoConfiguration`, MinIO and COS adapters.

**Interfaces:** Read/write/stat/presign/delete carry the owning file or durable write intent, exact provider/bucket/key and genuine APP execution. Global storage configuration and bucket bootstrap are explicit PLATFORM resources. Presign is bounded by current grant and credential expiry.

- [ ] RED wrong owner/target/intent and revoke before SDK dispatch. Confirm original write intent is retained for UNKNOWN and late cleanup honors Hold. Check real MinIO with synthetic credentials and COS SDK behavior.
- [ ] Extend the existing reserve/write/complete contract to all external writes. Use owned client generation and credential callbacks for MinIO SigV4 and COS native Tencent material. Initialize buckets under platform authorization. Preserve file access, bounded reads, checksums and deletion ownership.
- [ ] GREEN file application/retention tests, real MinIO flow and COS assembly tests. Record outstanding presign expiry and already-started streams separately. Commit.

### Task 8: Verify native revision cutovers

**Files:** module import adapters and their migration integration fixtures, operations and verification report.

- [ ] Assert import enumeration covers published JDBC queries, live source revisions, nonterminal Outbox/pinned Jobs, active subscriptions, Sandbox instances/eligible route revisions, control/runtime refs, files and live write intents. Test unavailable source and source drift before cutover.
- [ ] Run the shared staged verifier with synthetic actual materials and controlled connections. Verify rollback, reentry, all scopes, unchanged delivered SQL and zero physical foreign keys. Run scoped backend suites and native gates, then record evidence and commit.
