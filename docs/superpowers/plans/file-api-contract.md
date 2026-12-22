# File API contract (updated: bindings retained)

The user's correction retains FileBinding/ExpectedFileBinding, native role replacement, processing bindings, reference/lifecycle and App/tenant checks. Existing command fields and service signatures remain unless explicitly listed below. FileVisibility/FileSensitivityLevel remain descriptive metadata only, never authorization. No permission/business access policy/owner authorization/execution authorization registry remains.

## Schema

Keep file_asset and file_binding, all current columns. Only add nullable `file_asset.upload_maximum_bytes bigint`, immediately after uploadExpiresAt in FileAsset record. No source_app_id/execution_reference on asset: App and actual SYSTEM executionReference remain on ordinary binding. Keep upload_expires_at after remote completion for repeat create semantics. Drop only file_internal_artifact_upload_grant. No IM table deletion.

## FileApplicationService

constructor(FileRepository,ObjectStoragePort,Supplier<Long>,FileCodeGenerator,Clock,FileProperties,List<FileMutationGuard>) (access registry removed; domain lifecycle guards retained).

Existing upload/read/owned/reserve/bind/unbind/list/delete commands and method signatures stay intact. No new HTTP uploads/discard endpoints.

Renames (same parameters/return types):
- authorizeContentAccess -> describeContentAccess
- authorizeOwnedContentAccess -> describeOwnedContentAccess
- authorizeOwnedContentAccessForUpdate -> describeOwnedContentAccessForUpdate
- authorizeProcessingSource -> describeProcessingSource (both overloads; still validates/locks original binding ID)
- AuthorizedInternalFileReadCommand -> ReadReferencedInternalFileCommand (same fields)
- describeAuthorizedInternalFile -> describeReferencedInternalFile
- readAuthorizedInternalFile -> readReferencedInternalFile

Keep InternalProcessingBindingService, TemporaryFileLifecycleApplicationService, ExpectedFileBinding and all FileRepository signatures. InternalArtifactBindingPolicy/Registry remain: creatable/deletable roles are domain lifecycle constraints. FileMutationGuard.requireMutable(FileAsset,FileBinding,FileAccessAction) preserves published/material reference mutation protection; it does not evaluate caller access.

## InternalArtifactApplicationService

constructor(FileRepository,ObjectStoragePort,Supplier<Long>,FileCodeGenerator,Clock,FileProperties,InternalArtifactBindingPolicyRegistry,AppContextResolver,List<FileMutationGuard>).

Existing CreateInternalArtifactCommand, createDirect/createDirectForExecution, DeleteExclusiveInternalArtifactsCommand/deleteExclusive stay intact (including targetBinding and business references).

Replace remote grant API:
- CreateInternalFileUploadCommand(Long tenantId,Long sourceAppId,ExpectedFileBinding targetBinding,long maximumBytes,Duration ttl,String idempotencyKey,String executionReference)
- InternalFileUploadResult(String fileCode,Instant expiresAt,long maximumBytes)
- createUpload(CreateInternalFileUploadCommand) -> InternalFileUploadResult
- IssueInternalFileUploadUrlCommand(Long tenantId,Long sourceAppId,String fileCode,String contentType,Duration ttl)
- issueUploadUrl(command) -> InternalFileUploadUrl(String fileCode,URI uploadUrl,String uploadMethod,Map<String,String> headers,Instant expiresAt)
- FinalizeInternalArtifactCommand(Long tenantId,Long sourceAppId,String fileCode,String contentType,long sizeBytes,String checksumSha256)
- finalizeUpload(command) -> InternalFileDescriptor
- CancelInternalFileUploadCommand(Long tenantId,Long sourceAppId,String fileCode,String executionReference)
- cancelUpload(command) -> void

Reservation is file_asset PENDING_UPLOAD plus ordinary file_binding created immediately. uploaded object metadata/maximum/expiry/state remain validated, type/slot allowlist belongs to stage receipt. Cancellation deletes only pending upload, leaves finalized artifact unchanged, and rejects late finalize after cancel. SYSTEM execution source stays in bound_execution_reference. Grant classes/table/repository/retention contributor removed; generic asset/binding lifecycle stays.

TemporaryFileLifecycleApplicationService constructor adds List<FileMutationGuard> after transactionManager. InternalFileUploadRetentionContributor replaces grant cleanup, scanning incomplete assets via new InternalFileUploadCleanupRepository (separate port; no FileRepository signature changes). Cancel marks BLOCKED and retries storage cleanup until expiry cleanup safely deletes asset/binding.

## Explicit native-owned internal read

Ordinary ReadReferencedInternalFileCommand now always constrains both FILE_CODE and FILE_ID to runtimeTenantId plus App and exact active binding. It cannot read another tenant.

For native APP-shared metadata only, the native adapter resolves and validates the owner scope and exact published reference, then calls:
- ReadOwnedInternalFileCommand(InternalFileExecutionContext context,Long runtimeTenantId,Long ownerTenantId,String fileCode,ExpectedFileBinding expectedBinding,Set<String> allowedContentTypes)
- describeOwnedInternalFile(command) -> InternalFileDescriptor
- readOwnedInternalFile(command,int maxBytes) -> InternalFileContent

This explicit path reads by ownerTenantId plus App and exact binding, while runtimeTenantId remains the execution tenant. It shares state/MIME/budget/hash/EOF and binding revalidation with ordinary internal reads. No HTTP endpoint accepts ownerTenantId. Cancellation cleanup runs after transaction commit; rollback keeps the remote object, and BLOCKED assets remain expiry cleanup candidates.
