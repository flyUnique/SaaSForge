# Credential Unification HTTP Consumer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task by task.

**Goal:** Complete the second credential adoption batch for outbound notification channels, HTTP AI/OCR, cross-environment publication and Workflow HTTP.

**Architecture:** Retain each owning resource and its execution protocol. Resolve credentials under the registered owner, exact target, current authority and a bounded dispatch permit. Supply a scoped migration for each converted source.

**Spec:** [Approved credential unification design](../specs/2026-11-09-credential-consumer-unification-design.md)

## Global Constraints

- Use the first batch's explicit tenant, App and platform owner contracts and trusted execution proof.
- Protect precise target, native protocol, revision and current grant. Configuration IDs and payloads cannot bypass owned entry points.
- Capture real dispatch before network effects. Preserve a known response or UNKNOWN without unsafe replay. Keep authentication material in the adapter lease.
- Deliver one appended migration sequence per required change, with verified source import and no automatic fallback.
- Existing permitted application behavior and independent business statuses are the acceptance baseline. All audit actors and source IDs come from trusted context.

## Review Focus

- MIME headers, attachments and routing must survive SMTP credential changes. Task 1 includes controlled mail authentication and data equality.
- Wrapped SMS token is a provider protocol field. DingTalk robot token and optional signing key have distinct uses. Tasks 2 and 3 check the actual wire request and leakage.
- Streaming completion and OCR request/response mapping must survive credential admission. Task 4 tests current input modes, endpoint scope and provider result classification.
- A publication key for one environment cannot be forwarded to another. Task 5 retains the target identity/receipt gate and proves wrong-target refusal.
- HTTP completion cannot race the Workflow wait record. Task 6 tests rollback, success, crash recovery, UNKNOWN and old attempt results.

### Task 1: SMTP authentication

**Files:** notification `SmtpEmailMessageChannelPort`, `EmailChannelSettingsService`, `EmailChannelProperties`, email auto configuration and app integration. Extend the owning mail connection's configuration, console settings and migration. Test with `SmtpEmailMessageChannelPortTest`, `EmailChannelSettingsServiceTest` and `NotificationEmailAutoConfigurationTest`.

**Interfaces:** Bind USERNAME_PASSWORD to the actual registered SMTP connection identity and configured TLS policy. Resolve current owner from account/provider configuration and actual dispatch. Keep SMTP session setup and existing MIME content behavior.

- [x] RED controlled SMTP challenge with synthetic account and expected username/password. Assert a disabled binding and cross-App binding create no network send, and the permitted message has the original sender, rendered body and attachment names/content.
- [x] Load material only when admitting an actual mail send. Construct or borrow the mail transport through the bounded native lease. Update owning configuration and console to use references. Import authorized environment username/password for the matching connection and scope, with verification before switch.
- [x] GREEN exact email unit/context tests and the local authenticated SMTP fixture. Exercise import and old delivery records. Commit.

### Task 2: Wrapped SMS Token

**Files:** `AliyunWrappedSmsProperties`, `HttpAliyunWrappedSmsGateway`, `AliyunWrappedDomesticSmsSender`, `AliyunWrappedGlobalSmsSender`, notification app assembly and configuration. Use `AliyunWrappedSmsMessageChannelPortTest` and `NotificationAliyunWrappedSmsAutoConfigurationTest`.

**Interfaces:** Use API_KEY material in the provider's token field. The declared domestic/global target, source App/tenant and sending attempt define authority. Preserve caller-selected provider binding and the original endpoint/API code.

- [x] RED controlled HTTP request checks token in the existing JSON field and expected target. Wrong-target, stale and revoked bindings must generate zero requests. Assert durable job and log output exclude token and SMS body where existing contracts require it.
- [x] Resolve and inject only inside the gateway adapter. Register exact provider identity, import authorized token and switch configuration, then retire the old live property read.
- [x] GREEN sender routing, provider adapter, auto configuration and owned Job tests. Commit.

### Task 3: DingTalk robot

**Files:** `MessageChannelAccountManagementService`, `EncryptedDingTalkRobotCredentialResolver`, `DingTalkRobotMessageChannelPort`, `HttpDingTalkRobotGateway`, account form/API and source importer. Extend the account's use of binding references.

**Interfaces:** Same robot target and wire protocol. API_KEY represents access token. Optional HMAC SIGNING_KEY has an independent purpose. Build the allowed URL and signature after authorized admission.

- [x] RED authenticated loopback receiver or controlled HTTP fixture with synthetic token, original timestamp/sign format and expected destination. Test partial bundle denial, existing group reachability and stable binding generation on rename.
- [x] Replace account-side long-term cipher reads with registered bundle admission. Parse and verify authorized original ciphertext for migration. Store public route plus explicit token/signature bindings. Regenerate the original wire request inside the adapter. Preserve account CAS and validation.
- [x] GREEN notification routing, account lifecycle, real PG import and controlled robot delivery. Commit.

### Task 4: HTTP AI and OCR Provider material

**Files:** AI `AiRuntimeAutoConfiguration`, `AiModelInvocationContext`, `OpenAiCompatibleModelProvider`; OCR `OcrProviderAutoConfiguration`, `OcrNativeProviderBinding`, `CustomHttpOcrProvider`; app provider registration/assembly and controlled import configuration. Preserve tenant file parse use of these same native adapters.

**Interfaces:** Provider identity is explicit and versioned. Bind API_KEY or BEARER_TOKEN to the registered endpoint and actual authorized invocation. If a deployment provider lacks a durable ID, create a scoped registration containing only its code, endpoint identity, version and binding. Route execution continues to choose the current provider through existing owner rules.

- [x] RED provider HTTP fixture for JSON and stream responses with real header authentication. Reject forged context, mismatched model/provider, revoked lease and another tenant's binding. Assert custom OCR input and response mapping match original protocol.
- [x] Resolve credentials per real call at the existing Provider adapter, including the first stream dispatch. Preserve existing `AiModelInvocationContext` trusted App/tenant with an actual attempt identity. Configure authorized old environment sources through import. No authentication values in route snapshots.
- [x] GREEN `OpenAiCompatibleModelProviderTest`, `OcrProviderAutoConfigurationTest`, `CustomHttpOcrProviderTest` and actual file parse formal/debug routing regressions. Commit.

### Task 5: Cross-environment publication

**Files:** metadata release `ReleasePromotionService`, `HttpReleaseTransport`, `ReleaseCredentialCipher` migration reader, app `MetadataReleaseWebConfiguration`, release target API/form and two-environment fixtures.

**Interfaces:** App-owned publication target binds API_KEY to precise target origin and target App identity. HTTP authentication uses `X-Api-Key`. Target proof, receipt lookup and installation idempotency retain original identities.

- [x] RED controlled target fixture for actual header, unauthorized App/target, duplicate receipt and failed target identity verification. Assert imported ciphertext remains absent from portable artifacts.
- [x] Reuse authoritative target metadata and owned execution identity. Convert existing encrypted target credential to a scoped binding in an authorized migration. Resolve the secret per transport request. Keep actual destination verification and receipt coordination.
- [x] GREEN target configuration, release transport, real PG import and two-environment publication flow. Commit.

### Task 6: Workflow HTTP node

**Files:** workflow graph node validation and `GraphWorkflowEngine` wait acceptance; app bridge under workflow; HTTP Job/terminal hook and owner policy; console workflow node registry, configuration editor and runtime result types. Reuse `WorkflowSignalService` and its owned signal identity.

**Interfaces:** A published node references Profile ID, method, relative path, allowed headers, optional JSON body and bounded timeout. Only statusCode, durationMillis, responseDigest and safe outcome enter node output. Wait subscription and Job acceptance commit together. Signal matching uses App, tenant, instance, node run, attempt and original Job.

- [x] RED application tests for immediate delivery after wait commit, wait rollback with zero calls, fast success, disabled profile, known non-2xx, UNKNOWN and late/duplicate terminal signals. Control the real receiver's call count. Check Job cannot be submitted or replayed through public generic task APIs.
- [x] Add the generic wait transaction extension and register HTTP node execution in app. Store stable attempt correlation and frozen request identity. Worker verifies real Job and waiting attempt before using shared invocation and current Profile policy. UNKNOWN is terminal. Publish the safe terminal signal through existing task coordination, including recovery with the original identity. Reuse the 30-second scanner.
- [x] GREEN workflow/runtime/HTTP/app regression and role-gated console browser flow, with cancellation and restart recovery. Commit.

After these tasks, run the affected backend modules, real PostgreSQL migration and no-physical-FK gate, frontend checks for changed console paths, and record exact integration evidence. The subsequent native connection and vendor plans use the same owner and use contracts.
