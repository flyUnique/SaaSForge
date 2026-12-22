# Credential Unification Provider SDK Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task by task.

**Goal:** Complete credential adoption for native OCR, native SMS, WeChat Pay and eSignbao.

**Architecture:** Reuse the typed cloud material and each module's official protocol adapter. Approve use against a pinned provider revision and the actual owner. Public callbacks resolve a registered verification purpose before deriving any business identity from the verified payload.

**Spec:** [Approved credential unification design](../specs/2026-11-09-credential-consumer-unification-design.md)

## Global Constraints

- Existing native protocols, legal no-auth modes, data scope and remote effect semantics are the regression baseline.
- Active business records retain exact provider and attempt identity. Publish, rotate, revoke and migrate via the original owning services.
- APP runtime supplies genuine source App and tenant. Anonymous inbound verification uses exact PLATFORM provider/merchant identity with no synthetic App.
- Temporary cloud session token requires trusted expiry. Existing protected file, session and secret data stays within its original owner and lifetime.
- Report controlled protocol, application and real external account acceptance separately.

## Review Focus

- OCR provider authorization must cover both branches of AsyncJob, synchronous document/region/debug paths and the native call fence. Tasks 1 and 2 enumerate these paths and preserve pinned Huawei targets.
- Tencent SMS routing uses actual provider and attempt facts. Task 3 prevents fallback or forged delivery claims.
- A payment callback cannot select a credential with an unverified order or tenant ID. Task 4 verifies public key ID, signature, v3 encryption and trusted merchant ownership.
- eSign signing, callback verification and pre-signed transfer have separate authority. Task 5 covers conversion and signing paths plus key rotation.
- Provider evidence and retention must cover expired STS, safe changeover and loss of remote result. Task 6 aggregates real coverage.

### Task 1: Native OCR entrypoints and Aliyun/Tencent SDKs

**Files:** OCR `OcrProviderAutoConfiguration`, `OcrAsyncJobHandler`, `SynchronousOcrRecognitionService`, `OcrProviderRequest`, `AliyunOcrProvider`, `TencentOcrProvider` and app credential registry. Update actual file-parsing `DocumentOcrExtractProcessor`, `OcrLayoutFileParseRegionDetector` and `FileParseDebugCompareService` use paths.

**Interfaces:** Reuse batch 3 CLOUD_ACCESS_KEY. Validate ALIYUN/TENCENT vendor, actual endpoint, region and type in the owning adapter. Restore source App/tenant and attempt from the real Job/recognition or verified synchronous calling record. Keep existing provider registry/SPI precedence and supported operations.

- [ ] RED actual SDK request construction and scoped admission for both AsyncJob sources, synchronous document, region and debug paths. Wrong provider, expired temporary key or unverified caller produces no request.
- [ ] Bind native provider configuration to typed shared material. Open SDK clients only under actual provider lease and preserve deadline and provider DTO/response mappings. Import actual authorized Spring properties for each existing enabled provider, including explicit trusted expiry for temporary keys.
- [ ] GREEN Aliyun/Tencent Provider, OCR profile, async and sync tests with Spring assembly and controlled cloud fixtures. Commit.

### Task 2: Volcengine/Huawei signing and pinned OCR targets

**Files:** `VolcengineOcrProvider`, `VolcengineOcrRequestSigner`, `HuaweiOcrProvider`, `HuaweiOcrRequestSigner`, `NativeOcrRecognitionService`, file parse native target/claim adapters and the revision import reader.

**Interfaces:** Vendor-specific typed keys, exact approved endpoint/region/operation and Huawei project. Preserve native HMAC canonical request and optional session header. Use claim/operation/fence before dispatch. Historical Huawei manifest digest remains immutable. New manifests contain non-secret config and binding identity. Explicit historical equivalence association links verified old revision to the imported credential.

- [ ] RED wire signatures and modes for both providers, expired STS, real return/replay and lost response. Verify one active historical Huawei profile and one unauthorized modified target.
- [ ] Resolve vendor material at dispatch, preserve original providers' limits/format and error mapping. Enumerate published profiles and in-flight calls before cutover, attach exact authenticated source, and preserve original historical targets. New version identities include actual new binding, never a digest of raw secret bytes.
- [ ] GREEN provider signature, native routing, formal file parse/debug and scope/authorization regressions. Commit.

### Task 3: Tencent native SMS

**Files:** `NotificationTencentSmsAutoConfiguration`, `TencentCloudSmsProperties`, `SdkTencentCloudSmsGateway`, `TencentCloudSmsMessageChannelPort`, `RoutingSmsMessageChannelPort`, notification dispatch and app provider binding registry.

**Interfaces:** Existing TENCENT_CLOUD route and GLOBAL provider resource use vendor-specific credentials. Send App/tenant/delivery/attempt from actual owning flow. Keep exact SDK AppID, endpoint, region, sign and original ordered template parameters.

- [ ] RED selected-route Tencent SDK request with two App contexts. Prove incorrect Job/delivery or revoked key cannot dispatch or switch to another provider.
- [ ] Inject through native adapter lease. Import actual effective deployment input including Apollo settings. Keep delivery state, provider errors, template/phone contracts and all existing routes.
- [ ] GREEN Tencent SDK, sender/route/catalog and application-level notify flow for real THREAD/MQ execution facts. Commit.

### Task 4: WeChat Pay

**Files:** `WechatPayAutoConfiguration`, `WechatPayCredentialLoader`, `SdkWechatJsapiGateway`, `WechatJsapiPaymentChannelAdapter`, `PaymentApplicationService`, callback controller and provider registration. Credential kind/codec adds a typed AES_256_GCM symmetric key with 32-byte validation. Version the public RSA verification trust set in merchant configuration.

**Interfaces:** Separate merchant RSA signing, official response/callback verification and API v3 decryption. Merchant resource binds actual merchant ID, AppID, endpoint and serial. Outbound start/query/close recovers real payment/attempt. Registered callback selects public verification by serial within a bounded configured trust set, verifies exact raw bytes before resolving payment. Decryption can use current and one explicitly registered overlap key with an owner and bounded expiry. No generic business replays. Preserve current merchant check and amount/currency semantics.

- [ ] RED controlled RSA/AES callbacks, wrong key/serial/merchant, wrong amount, duplicate/late ACK, revocation and overlapping valid rotation window. Verify response and prepay launch signatures with a local SDK-compatible fixture.
- [ ] Wire existing official SDK with scoped operations and owned registration. Import authorized PEM and v3 material. Remove live direct key/file reads after cutover. For outstanding attempts use original authorized merchant target. Keep human transfer behavior.
- [ ] GREEN payment SDK, real PG confirmation and callback flow. Report real merchant tests only with an authorized configured test environment. Commit.

### Task 5: eSignbao signing, callback and document operations

**Files:** `EsignProviderAutoConfiguration`, `DefaultEsignbaoHttpClient`, `EsignbaoProviderPort`, `EsignbaoCallbackVerifier`, `EsignCallbackApplicationService`, prepare/archive Job handlers and `EsignDocumentConversionApplicationService`. App registry, controller and authorized import.

**Interfaces:** Native HMAC binding for registered outbound API target. Independent inbound verification binding per registered provider AppID. Keep the old effective callback key during import, including deployments with shared outbound key, by explicitly recording separate authorized purposes. Presigned upload/download uses existing short-term authorization. Real flow/Job or conversion/file action supplies APP ownership.

- [ ] RED wire canonical signature, callback query/body HMAC and signature expiry. Include duplicate event, wrong provider AppID, unauthorized document conversion and old archive Job. Test explicit old-effective-secret import and loss of remote result.
- [ ] Resolve signing at `sendOpenApi`, and verification from the registered inbound trust resource. Preserve signature request data, 5-minute callback window, signer/flow actions, receipt semantics and transfer host gates. Convert each allowed provider configuration with explicit source proof.
- [ ] GREEN signing, document, callback, context and PostgreSQL migration flow. Report genuine supplier test environment evidence separately. Commit.

### Task 6: Complete release acceptance

**Files:** migration/permission and assembly tests, controlled application fixtures and consolidated evidence report. Update active system and operator docs to reflect exact migration and capability facts.

- [ ] Verify every planned consumer with its actual normal entrypoint, two Apps, two tenants and declared platform usages. Capture original pinned revisions and old-source rejection, expiry, rotation, revoked-client drain, new DB and existing complete DB cutover.
- [ ] Run each batch's targeted gates plus repository backend clean test, frontend lint/typecheck/test/build/design, PostgreSQL zero-FK and audit checks, real Broker and local provider fixtures. Record actual executed and skipped external cases without folding them into controlled passes.
- [ ] Perform final whole-branch review. Resolve scope, credentials disclosure, migration and workflow/notification regressions before final commit.
