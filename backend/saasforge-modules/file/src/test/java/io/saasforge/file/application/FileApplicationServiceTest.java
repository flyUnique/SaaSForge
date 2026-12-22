package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class FileApplicationServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-08T00:00:00Z"), ZoneOffset.UTC);


    @Test
    void authenticatedUserNeedsNoFilePermissionToUploadAndRead() {
        var repository = new RecordingFileRepository();
        var storage = new RecordingObjectStorage();
        var service = newService(repository, storage);
        var base = adminContext(Set.of());
        var caller = new SecurityContext(base.tenantContext(), base.appContext(), base.actor(), Set.of(), Set.of(), List.of(), "no-file-permission");
        assertThatCode(() -> {
            var asset = service.directUpload(new DirectFileUploadCommand(caller, "hello.txt", "text/plain", 4L, null,
                    "ATTACHMENT", "test", "10", "SOURCE", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                    "permission-free", new ByteArrayInputStream(new byte[] {1, 2, 3, 4})));
            assertThat(service.getByCode(caller, asset.fileCode())).isEqualTo(asset);
            var reader = new SecurityContext(caller.tenantContext(), caller.appContext(),
                    new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 99L, "Different user", null),
                    Set.of(), Set.of(), List.of(), "other-user");
            assertThat(service.getByCode(reader, asset.fileCode())).isEqualTo(asset);
            assertThat(service.createAccessUrl(new CreateFileAccessUrlCommand(reader, asset.fileCode(),
                    FileAccessAction.PREVIEW, "test", "10")).fileCode()).isEqualTo(asset.fileCode());
        }).doesNotThrowAnyException();
    }

    @Test
    void metadataLookupRejectsAnAppWithoutAnActiveBinding() {
        var repository = new RecordingFileRepository();
        var storage = new RecordingObjectStorage();
        var service = newService(repository, storage);
        var original = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        var asset = service.directUpload(new DirectFileUploadCommand(original, "hello.txt", "text/plain", 4L, null,
                "ATTACHMENT", "test", "10", "SOURCE", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                "scope-test", new ByteArrayInputStream(new byte[] {1, 2, 3, 4})));
        var other = new SecurityContext(original.tenantContext(), new io.saasforge.security.AppContext(2L, "other", "Other", 0L),
                original.actor(), Set.of(), Set.of(), List.of(), "other-app");
        assertThatThrownBy(() -> service.getByCode(other, asset.fileCode())).isInstanceOf(FileAccessDeniedException.class);
    }

    @Test
    void ownedMetadataUsesExactAppAndPhysicalOwnerWithoutFilePermissions() {
        var repository = new RecordingFileRepository();
        var storage = new RecordingObjectStorage(); storage.supportsBoundedReads = true;
        var service = newService(repository, storage);
        var uploader = adminContext(Set.of());
        var asset = service.directUpload(new DirectFileUploadCommand(uploader, "template.pdf", "application/pdf", 4L, null,
                "TEMPLATE", "template", "20", "SOURCE", FileVisibility.COMPLIANCE, FileSensitivityLevel.RESTRICTED,
                "owned", new ByteArrayInputStream(new byte[] {1,2,3,4})));
        var caller = new SecurityContext(new TenantContext(2L,"other","ORGANIZATION","Other",0L), uploader.appContext(), uploader.actor(), Set.of(), Set.of(), List.of(), "owned");
        var command = new ReadOwnedFileContentCommand(caller, 1L, asset.fileCode(), FileAccessAction.DOWNLOAD,
                new ExpectedFileBinding("template","20","SOURCE"), Set.of("application/pdf"));
        assertThat(service.describeOwnedContentAccess(command).fileId()).isEqualTo(asset.fileId());
        assertThat(service.readAppSharedContentForAccessBounded(new ReadAppSharedFileContentCommand(caller,1L,asset.fileCode(),
                FileAccessAction.PREVIEW, command.expectedBinding(),command.allowedContentTypes()),4).bytes()).containsExactly(1,2,3,4);
        assertThatThrownBy(() -> service.getByCode(caller,asset.fileCode())).isInstanceOf(FileNotFoundException.class);
        assertThatThrownBy(() -> service.describeOwnedContentAccess(new ReadOwnedFileContentCommand(caller,2L,asset.fileCode(),
                FileAccessAction.DOWNLOAD,command.expectedBinding(),command.allowedContentTypes()))).isInstanceOf(FileNotFoundException.class);
    }

    @Test
    void rejectsFileAccessThroughAnotherAppsBusinessBinding() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext first = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        SecurityContext second = new SecurityContext(first.tenantContext(),
                new io.saasforge.security.AppContext(2L, "app-two", "App Two", 0L), first.actor(),
                first.roleCodes(), first.permissionCodes(), first.dataScopes(), "trace-app-two");
        FileAsset file = service.directUpload(new DirectFileUploadCommand(first, "proof.png", "image/png", 4L, "proof-sha",
                "UPLOAD", "record", "record-1", "proof", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                "app-one-proof", new ByteArrayInputStream(new byte[]{1, 2, 3, 4})));
        assertThatThrownBy(() -> service.createAccessUrl(new CreateFileAccessUrlCommand(second, file.fileCode(),
                FileAccessAction.PREVIEW, "record", "record-1"))).isInstanceOf(FileAccessDeniedException.class);
        assertThat(storage.presignedAccessRequests).isEmpty();
    }

    @Test
    void rejectsOversizedPresignedUploadBeforePersistingOrCallingStorage() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);

        assertThatThrownBy(() -> service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "oversized.pdf",
                "application/pdf",
                25L * 1024 * 1024 + 1,
                null,
                "KYC_IDENTITY",
                "document_case",
                "kyc_oversized",
                "identity_document",
                FileVisibility.COMPLIANCE,
                FileSensitivityLevel.RESTRICTED,
                "idem-oversized"
        )))
                .isInstanceOf(FileValidationException.class)
                .hasMessageContaining("maximum allowed size");

        assertThat(repository.assets).isEmpty();
        assertThat(storage.presignedUploadRequests).isEmpty();
    }

    @Test
    void createsPresignedUploadBackedByPendingFileAsset() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);

        PresignedFileUploadResult result = service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "passport.pdf",
                "application/pdf",
                2048L,
                "sha256-value",
                "KYC_IDENTITY",
                "document_case",
                "kyc_001",
                "identity_document",
                FileVisibility.COMPLIANCE,
                FileSensitivityLevel.RESTRICTED,
                "idem-1"
        ));

        assertThat(result.fileCode()).isEqualTo("file_0001");
        assertThat(result.uploadUrl()).isEqualTo(URI.create("https://storage.local/upload/file_0001"));
        assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-07-08T00:15:00Z"));
        assertThat(repository.assets).singleElement().satisfies(asset -> {
            assertThat(asset.fileCode()).isEqualTo("file_0001");
            assertThat(asset.objectKey()).isEqualTo("test/platform-default/file_0001.pdf");
            assertThat(asset.status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
            assertThat(asset.uploadMode()).isEqualTo(FileUploadMode.PRESIGNED);
            assertThat(asset.uploadExpiresAt()).isEqualTo(Instant.parse("2026-07-08T00:15:00Z"));
        });
        assertThat(repository.bindings).singleElement().satisfies(binding -> {
            assertThat(binding.bizType()).isEqualTo("document_case");
            assertThat(binding.bizId()).isEqualTo("kyc_001");
            assertThat(binding.visibility()).isEqualTo(FileVisibility.COMPLIANCE);
        });
        assertThat(storage.presignedUploadRequests).singleElement().satisfies(request -> {
            assertThat(request.objectKey()).isEqualTo("test/platform-default/file_0001.pdf");
            assertThat(request.contentType()).isEqualTo("application/pdf");
            assertThat(request.sizeBytes()).isEqualTo(2048L);
        });
    }

    @Test
    void completesPresignedUploadUsingFileCodeAndObjectMetadata() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        PresignedFileUploadResult result = service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "passport.pdf",
                "application/pdf",
                2048L,
                "sha256-value",
                "KYC_IDENTITY",
                "document_case",
                "kyc_001",
                "identity_document",
                FileVisibility.COMPLIANCE,
                FileSensitivityLevel.RESTRICTED,
                "idem-1"
        ));
        storage.metadata = new ObjectMetadata(
                "test/platform-default/file_0001.pdf",
                "application/pdf",
                2048L,
                "sha256-value"
        );

        FileAsset completed = service.completeUpload(new CompleteFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                result.fileCode(),
                "sha256-value"
        ));

        assertThat(completed.status()).isEqualTo(FileAssetStatus.AVAILABLE);
        assertThat(completed.uploadExpiresAt()).isNull();
        assertThat(repository.findAssetByCode(1L, result.fileCode())).contains(completed);
    }

    @Test
    void directUploadStoresObjectAndCreatesAvailableFileAsset(CapturedOutput output) {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);

        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "proof.png",
                "image/png",
                4L,
                "proof-sha",
                "PAYMENT_PROOF",
                "bill",
                "bill_001",
                "payment_proof",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "idem-2",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        assertThat(file.status()).isEqualTo(FileAssetStatus.AVAILABLE);
        assertThat(file.objectKey()).isEqualTo("test/platform-default/file_0001.png");
        assertThat(storage.putObjectRequests).singleElement()
                .extracting(PutObjectRequest::objectKey)
                .isEqualTo("test/platform-default/file_0001.png");
        assertThat(output.getOut())
                .contains("fileDirectUploadCompleted tenantId=1")
                .contains("fileCode=file_0001")
                .contains("bizType=bill")
                .contains("bizId=bill_001")
                .contains("bizRole=payment_proof")
                .contains("visibility=INTERNAL")
                .contains("sensitivity=INTERNAL")
                .contains("traceId=trace-test")
                .doesNotContain("proof.png")
                .doesNotContain("test/platform-default/file_0001.png")
                .doesNotContain("proof-sha");
    }

    @Test
    void directUploadCalculatesChecksumWhenRequestOmitsChecksum() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        byte[] content = new byte[]{1, 2, 3, 4};
        String expectedChecksum = sha256(content);

        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "proof.png",
                "image/png",
                (long) content.length,
                null,
                "PAYMENT_PROOF",
                "bill",
                "bill_001",
                "payment_proof",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "idem-2",
                new ByteArrayInputStream(content)
        ));

        assertThat(file.checksumSha256()).isEqualTo(expectedChecksum);
        assertThat(storage.putObjectRequests).singleElement()
                .extracting(PutObjectRequest::checksumSha256)
                .isEqualTo(expectedChecksum);
        assertThat(repository.findAssetByCode(1L, file.fileCode()))
                .get()
                .extracting(FileAsset::checksumSha256)
                .isEqualTo(expectedChecksum);
    }

    @Test
    void directUploadNormalizesJpgContentTypeBeforeSavingAssetAndObject() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);

        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "statement.jpg",
                "image/jpg",
                4L,
                null,
                "SECONDARY_APP_ACCOUNTING_SOURCE",
                "SECONDARY_APP_ACCOUNTING_BOOK",
                "book-1",
                "BANK_STATEMENT_SOURCE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "statement-jpg-upload",
                new ByteArrayInputStream("jpeg".getBytes(StandardCharsets.UTF_8))
        ));

        assertThat(file.contentType()).isEqualTo("image/jpeg");
        assertThat(storage.putObjectRequests).singleElement()
                .extracting(PutObjectRequest::contentType)
                .isEqualTo("image/jpeg");
    }

    @Test
    void presignedUploadNormalizesJpgContentTypeBeforeCreatingUploadGrant() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);

        service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "statement.jpg",
                "image/jpg",
                2048L,
                null,
                "SECONDARY_APP_ACCOUNTING_SOURCE",
                "SECONDARY_APP_ACCOUNTING_BOOK",
                "book-1",
                "BANK_STATEMENT_SOURCE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "statement-jpg-presigned"
        ));

        assertThat(repository.assets).singleElement()
                .extracting(FileAsset::contentType)
                .isEqualTo("image/jpeg");
        assertThat(storage.presignedUploadRequests).singleElement()
                .extracting(PresignedUploadRequest::contentType)
                .isEqualTo("image/jpeg");
    }

    @Test
    void directUploadReplacingActiveRoleUnbindsPreviousPreviewBinding() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));

        FileAsset first = service.directUpload(new DirectFileUploadCommand(
                context,
                "preview-v1.pdf",
                "application/pdf",
                4L,
                "sha-v1",
                "PDF_PREVIEW",
                "company_form",
                "form_001",
                "PDF_PREVIEW",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "pdf-preview:v1",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));
        FileAsset second = service.directUploadReplacingActiveRole(new DirectFileUploadCommand(
                context,
                "preview-v2.pdf",
                "application/pdf",
                4L,
                "sha-v2",
                "PDF_PREVIEW",
                "company_form",
                "form_001",
                "PDF_PREVIEW",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "pdf-preview:v2",
                new ByteArrayInputStream(new byte[]{5, 6, 7, 8})
        ));

        assertThat(second.fileCode()).isNotEqualTo(first.fileCode());
        assertThat(repository.bindings).hasSize(2);
        assertThat(repository.bindings.stream().filter(binding -> binding.unboundAt() == null)).singleElement()
                .satisfies(binding -> {
                    assertThat(binding.fileId()).isEqualTo(second.fileId());
                    assertThat(binding.bizRole()).isEqualTo("PDF_PREVIEW");
                });
        assertThat(repository.bindings.stream().filter(binding -> binding.unboundAt() != null)).singleElement()
                .satisfies(binding -> {
                    assertThat(binding.fileId()).isEqualTo(first.fileId());
                    assertThat(binding.unboundAt()).isEqualTo(Instant.parse("2026-07-08T00:00:00Z"));
                });
        assertThat(repository.findAssetsByBizRef(1L, 1L, "company_form", "form_001"))
                .extracting(FileAsset::fileCode)
                .containsExactly(second.fileCode());
    }

    @Test
    void replacingSignedContractFileDoesNotUnbindGeneratedContractFile() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset generated = service.directUpload(new DirectFileUploadCommand(
                context,
                "generated.pdf",
                "application/pdf",
                4L,
                "sha-generated",
                "CONTRACT_GENERATED_FILE",
                "CONTRACT_INSTANCE",
                "7001",
                "CONTRACT_GENERATED_FILE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "contract-generated-pdf:7001:1:sha-generated",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));
        FileAsset firstSigned = service.directUpload(new DirectFileUploadCommand(
                context,
                "signed-v1.pdf",
                "application/pdf",
                4L,
                "sha-signed-v1",
                "ESIGN_SIGNED_FILE",
                "CONTRACT_INSTANCE",
                "7001",
                "ESIGN_SIGNED_FILE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "esign-signed:7001:v1",
                new ByteArrayInputStream(new byte[]{5, 6, 7, 8})
        ));

        FileAsset secondSigned = service.directUploadReplacingActiveRole(new DirectFileUploadCommand(
                context,
                "signed-v2.pdf",
                "application/pdf",
                4L,
                "sha-signed-v2",
                "ESIGN_SIGNED_FILE",
                "CONTRACT_INSTANCE",
                "7001",
                "ESIGN_SIGNED_FILE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "esign-signed:7001:v2",
                new ByteArrayInputStream(new byte[]{9, 10, 11, 12})
        ));

        assertThat(repository.findActiveBindingsByBizRef(1L, 1L, "CONTRACT_INSTANCE", "7001"))
                .extracting(FileBinding::fileId, FileBinding::bizRole)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(generated.fileId(), "CONTRACT_GENERATED_FILE"),
                        org.assertj.core.groups.Tuple.tuple(secondSigned.fileId(), "ESIGN_SIGNED_FILE")
                );
        assertThat(repository.bindings.stream()
                .filter(binding -> binding.fileId().equals(firstSigned.fileId())))
                .singleElement()
                .extracting(FileBinding::unboundAt)
                .isEqualTo(clock.instant());
    }

    @Test
    void listByBizRefAndRoleFiltersActiveFilesByBindingRole() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        service.directUpload(new DirectFileUploadCommand(
                context,
                "source.pdf",
                "application/pdf",
                4L,
                "sha-source",
                "ESIGN_SOURCE_FILE",
                "order",
                "123",
                "ORDER_ATTACHMENT",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "order_attachment:1001",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));
        FileAsset signed = service.directUpload(new DirectFileUploadCommand(
                context,
                "signed.pdf",
                "application/pdf",
                4L,
                "sha-signed",
                "ESIGN_SIGNED_FILE",
                "order",
                "123",
                "ESIGN_SIGNED_FILE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "esign_signed_file:1001",
                new ByteArrayInputStream(new byte[]{5, 6, 7, 8})
        ));

        assertThat(service.listByBizRefAndRole(context, "order", "123", "ESIGN_SIGNED_FILE"))
                .extracting(FileAsset::fileCode)
                .containsExactly(signed.fileCode());
    }

    @Test
    void directUploadReplacingActiveRoleKeepsPreviousBindingWhenNewObjectUploadFails() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset first = service.directUpload(new DirectFileUploadCommand(
                context,
                "preview-v1.pdf",
                "application/pdf",
                4L,
                "sha-v1",
                "PDF_PREVIEW",
                "company_form",
                "form_001",
                "PDF_PREVIEW",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "pdf-preview:v1",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));
        storage.failPutObject = true;

        assertThatThrownBy(() -> service.directUploadReplacingActiveRole(new DirectFileUploadCommand(
                context,
                "preview-v2.pdf",
                "application/pdf",
                4L,
                "sha-v2",
                "PDF_PREVIEW",
                "company_form",
                "form_001",
                "PDF_PREVIEW",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "pdf-preview:v2",
                new ByteArrayInputStream(new byte[]{5, 6, 7, 8})
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("putObject failed");

        assertThat(repository.findActiveBindingsByBizRef(1L, 1L, "company_form", "form_001"))
                .singleElement()
                .extracting(FileBinding::fileId)
                .isEqualTo(first.fileId());
    }

    @Test
    void customerCanCreatePresignedUploadForCustomerVisibleFile() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);

        PresignedFileUploadResult result = service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                customerContext(),
                "identity.jpg",
                "image/jpeg",
                4096L,
                null,
                "KYC_IDENTITY",
                "document_case",
                "kyc_customer_001",
                "identity_document",
                FileVisibility.CUSTOMER,
                FileSensitivityLevel.RESTRICTED,
                "idem-customer-1"
        ));

        assertThat(result.fileCode()).isEqualTo("file_0001");
        assertThat(repository.assets).singleElement()
                .extracting(FileAsset::createdByType)
                .isEqualTo(FileActorType.CUSTOMER);
    }

    @Test
    void customerUploadCanOnlyCreateCustomerVisibleBinding() {
        RecordingFileRepository repository = new RecordingFileRepository();
        FileApplicationService service = newService(repository, new RecordingObjectStorage());

        service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                customerContext(), "identity.pdf", "application/pdf", 100L, null,
                "KYC_IDENTITY", "document_case", "kyc_001", "identity_document",
                FileVisibility.CUSTOMER, FileSensitivityLevel.NORMAL, "customer-upload"
        ));

        assertThat(repository.bindings).singleElement()
                .extracting(FileBinding::visibility)
                .isEqualTo(FileVisibility.CUSTOMER);
    }

    @Test
    void customerUploadCanPreserveDescriptiveClassification() {
        FileApplicationService service = newService(
                new RecordingFileRepository(), new RecordingObjectStorage());

        assertThatCode(() -> service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                customerContext(), "identity.pdf", "application/pdf", 100L, null,
                "KYC_IDENTITY", "document_case", "kyc_001", "identity_document",
                FileVisibility.COMPLIANCE, FileSensitivityLevel.NORMAL, "customer-upload"
        )))
                .doesNotThrowAnyException();
    }

    @Test
    void createsAccessUrlForCallerWithoutFilePermissions() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "proof.png",
                "image/png",
                4L,
                "proof-sha",
                "PAYMENT_PROOF",
                "bill",
                "bill_001",
                "payment_proof",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "idem-2",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        FileAccessUrlResult result = service.createAccessUrl(new CreateFileAccessUrlCommand(
                adminContext(Set.of()),
                file.fileCode(),
                FileAccessAction.PREVIEW,
                "bill",
                "bill_001"
        ));

        assertThat(result.url()).isEqualTo(URI.create("https://storage.local/access/file_0001"));
        assertThat(storage.presignedAccessRequests).singleElement()
                .extracting(PresignedAccessRequest::objectKey)
                .isEqualTo("test/platform-default/file_0001.png");
    }

    @Test
    void readsContentForAccessWithCallerAuthorization() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        FileAsset file =
                service.directUpload(
                        new DirectFileUploadCommand(
                                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                                "contract.pdf",
                                "application/pdf",
                                7L,
                                null,
                                "CHANNEL_CONTRACT",
                                "channel_onboarding_application",
                                "10001",
                                "ESIGN_SIGNED_FILE",
                                FileVisibility.INTERNAL,
                                FileSensitivityLevel.INTERNAL,
                                "contract-1",
                                new ByteArrayInputStream(
                                        "pdfdata".getBytes(StandardCharsets.UTF_8))));

        var access =
                service.describeContentAccess(
                        new ReadFileContentForAccessCommand(
                                adminContext(Set.of()),
                                file.fileCode(),
                                FileAccessAction.PREVIEW,
                                "channel_onboarding_application",
                                "10001",
                                Set.of("application/pdf")));
        assertThat(access.fileCode()).isEqualTo(file.fileCode());
        assertThat(access.checksumSha256())
                .isEqualTo(sha256("pdfdata".getBytes(StandardCharsets.UTF_8)));
        assertThat(access.fileId()).isEqualTo(file.fileId());
        assertThat(storage.getObjectKeys).isEmpty();
        assertThat(storage.presignedAccessRequests).isEmpty();
        assertThatThrownBy(
                        () ->
                                service.describeContentAccess(
                                        new ReadFileContentForAccessCommand(
                                                adminContext(Set.of()),
                                                file.fileCode(),
                                                FileAccessAction.PREVIEW,
                                                "channel_onboarding_application",
                                                "other-record",
                                                Set.of("application/pdf"))))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(
                        () ->
                                service.describeContentAccess(
                                        new ReadFileContentForAccessCommand(
                                                adminContext(Set.of()),
                                                file.fileCode(),
                                                FileAccessAction.PREVIEW,
                                                "channel_onboarding_application",
                                                "10001",
                                                Set.of("image/png"))))
                .isInstanceOf(FileValidationException.class);
        assertThatThrownBy(
                        () ->
                                service.readContentForAccessBounded(
                                        new ReadFileContentForAccessCommand(
                                                adminContext(Set.of()),
                                                file.fileCode(),
                                                FileAccessAction.PREVIEW,
                                                "channel_onboarding_application",
                                                "10001",
                                                Set.of("application/pdf")),
                                        7))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(
                        () ->
                                service.readContentForAccessBounded(
                                        new ReadFileContentForAccessCommand(
                                                adminContext(Set.of()),
                                                file.fileCode(),
                                                FileAccessAction.PREVIEW,
                                                "channel_onboarding_application",
                                                "10001",
                                                Set.of("application/pdf")),
                                        6))
                .isInstanceOf(FileValidationException.class);
        assertThat(storage.getObjectKeys).isEmpty();
        FileContentResult result =
                service.readContentForAccess(
                        new ReadFileContentForAccessCommand(
                                adminContext(Set.of()),
                                file.fileCode(),
                                FileAccessAction.PREVIEW,
                                "channel_onboarding_application",
                                "10001",
                                Set.of("application/pdf")));

        assertThat(result.filename()).isEqualTo("contract.pdf");
        assertThat(result.contentType()).isEqualTo("application/pdf");
        assertThat(result.bytes()).isEqualTo("pdfdata".getBytes(StandardCharsets.UTF_8));
        assertThat(storage.getObjectKeys).containsExactly("test/platform-default/file_0001.pdf");
    }

    @Test
    void rejectsContentForAccessWhenContentTypeIsNotAllowed() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                4L,
                "contract-sha",
                "CHANNEL_CONTRACT",
                "channel_onboarding_application",
                "10001",
                "ESIGN_SOURCE_FILE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "contract-docx",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        assertThatThrownBy(() -> service.readContentForAccess(new ReadFileContentForAccessCommand(
                adminContext(Set.of()),
                file.fileCode(),
                FileAccessAction.PREVIEW,
                "channel_onboarding_application",
                "10001",
                Set.of("application/pdf")
        )))
                .isInstanceOf(FileValidationException.class)
                .hasMessageContaining("file content type is not supported for access");
        assertThat(storage.getObjectKeys).isEmpty();
    }

    @Test
    void customerCanCreateAccessUrlForCustomerVisibleOrderDeliverable() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "CI.pdf",
                "application/pdf",
                4L,
                "ci-sha",
                "ORDER_DELIVERABLE",
                "ORDER",
                "2081932292762132481",
                "ORDER_DELIVERABLE_GOVERNMENT",
                FileVisibility.CUSTOMER,
                FileSensitivityLevel.NORMAL,
                "order-deliverable-government",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        FileAccessUrlResult result = service.createAccessUrl(new CreateFileAccessUrlCommand(
                customerContext(),
                file.fileCode(),
                FileAccessAction.PREVIEW,
                "ORDER",
                "2081932292762132481"
        ));

        assertThat(result.url()).isEqualTo(URI.create("https://storage.local/access/file_0001"));
        assertThat(storage.presignedAccessRequests).singleElement()
                .extracting(PresignedAccessRequest::objectKey)
                .isEqualTo("test/platform-default/file_0001.pdf");
    }

    @Test
    void listByBizRefReturnsAllClassificationsInTheAppAndTenant() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "internal.pdf",
                "application/pdf",
                1L,
                null,
                "INTERNAL_NOTE",
                "document_case",
                "kyc_001",
                "internal_note",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "idem-internal",
                new ByteArrayInputStream(new byte[]{1})
        ));
        service.directUpload(new DirectFileUploadCommand(
                customerContext(),
                "identity.jpg",
                "image/jpeg",
                1L,
                null,
                "KYC_IDENTITY",
                "document_case",
                "kyc_001",
                "identity_document",
                FileVisibility.CUSTOMER,
                FileSensitivityLevel.RESTRICTED,
                "idem-customer-1",
                new ByteArrayInputStream(new byte[]{2})
        ));

        List<FileAsset> files = service.listByBizRef(customerContext(), "document_case", "kyc_001");

        assertThat(files).extracting(FileAsset::fileCode).containsExactly("file_0001", "file_0002");
    }

    @Test
    void createsInternalProcessingUrlForAnExplicitAllowedContentTypeWithTrustedSystemExecution() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "form.pdf", "application/pdf", 4L, "form-sha", "FORM",
                "document_case", "kyc_001", "form", FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL, "internal-processing", new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        InternalFileProcessingUrl result = service.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(1L, file.fileCode(), "ai", Set.of("application/pdf")), new io.saasforge.file.application.InternalFileExecutionContext(new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test-execution"));

        assertThat(result.contentType()).isEqualTo("application/pdf");
    }

    @Test
    void readsAvailableFileContentForInternalProcessing() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                context,
                "template.pdf",
                "application/pdf",
                7L,
                "checksum-1",
                "DOCUMENT_TEMPLATE_SOURCE",
                "document_template",
                "template-v1",
                "DOCUMENT_TEMPLATE_SOURCE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "template-upload-1",
                new ByteArrayInputStream("pdfdata".getBytes(StandardCharsets.UTF_8))
        ));

        InternalFileContent content = service.readInternalContent(new ReadInternalFileContentCommand(
                context.tenantId(),
                asset.fileCode(),
                "document_template_source",
                Set.of("application/pdf")
        ), new io.saasforge.file.application.InternalFileExecutionContext(new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test-execution"));

        assertThat(content.fileCode()).isEqualTo(asset.fileCode());
        assertThat(content.filename()).isEqualTo("template.pdf");
        assertThat(content.contentType()).isEqualTo("application/pdf");
        assertThat(content.bytes()).isEqualTo("pdfdata".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void boundedInternalReadChecksBindingAndUsesTrustedSystemAudit() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        storage.supportsBoundedReads = true;
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        byte[] bytes = pngHeader();
        FileAsset asset = uploadInternalPage(service, context, bytes);
        var command = new ReadInternalFileContentCommand(context.tenantId(), asset.fileCode(),
                "file-parse-multimodal-ai", Set.of("image/png"),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));

        InternalFileContent content = service.readInternalContentBounded(command, context, bytes.length);

        assertThat(content.bytes()).isEqualTo(bytes);
        assertThat(storage.boundedReadLimits).containsExactly(bytes.length);
        assertThat(storage.getObjectKeys).isEmpty();
    }

    @Test
    void boundedInternalReadUsesExactBindingLookupWhenBusinessReferenceListIsStale() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        storage.supportsBoundedReads = true;
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        byte[] bytes = pngHeader();
        FileAsset asset = uploadInternalPage(service, context, bytes);
        repository.staleBusinessReferenceReads = true;
        var command = new ReadInternalFileContentCommand(context.tenantId(), asset.fileCode(),
                "file-parse-multimodal-ai", Set.of("image/png"),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));

        InternalFileContent content = service.readInternalContentBounded(command, context, bytes.length);

        assertThat(content.bytes()).isEqualTo(bytes);
    }

    @Test
    void boundedInternalReadRejectsWrongBindingOrOversizedMetadataBeforeReadingStorage() {
        RecordingObjectStorage storage = new RecordingObjectStorage();
        storage.supportsBoundedReads = true;
        FileApplicationService service = newService(new RecordingFileRepository(), storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        byte[] bytes = pngHeader();
        FileAsset asset = uploadInternalPage(service, context, bytes);
        var wrongBinding = new ReadInternalFileContentCommand(context.tenantId(), asset.fileCode(),
                "file-parse-multimodal-ai", Set.of("image/png"),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", "302", "PREPROCESS_PAGE"));
        var correctBinding = new ReadInternalFileContentCommand(context.tenantId(), asset.fileCode(),
                "file-parse-multimodal-ai", Set.of("image/png"),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));

        assertThatThrownBy(() -> service.readInternalContentBounded(wrongBinding, context, bytes.length))
                .isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> service.readInternalContentBounded(correctBinding, context, bytes.length - 1))
                .isInstanceOf(FileValidationException.class);
        assertThat(storage.boundedReadLimits).isEmpty();
        assertThat(storage.getObjectKeys).isEmpty();
    }

    @Test
    void boundedInternalReadRejectsStorageSizeMismatch() {
        RecordingObjectStorage storage = new RecordingObjectStorage();
        storage.supportsBoundedReads = true;
        FileApplicationService service = newService(new RecordingFileRepository(), storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        byte[] bytes = pngHeader();
        FileAsset asset = uploadInternalPage(service, context, bytes);
        storage.objects.put(asset.objectKey(), new GetObjectResponse(asset.objectKey(), "image/png",
                (long) bytes.length, null, new byte[bytes.length + 1]));
        var command = new ReadInternalFileContentCommand(context.tenantId(), asset.fileCode(),
                "file-parse-multimodal-ai", Set.of("image/png"),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));

        assertThatThrownBy(() -> service.readInternalContentBounded(command, context, bytes.length))
                .isInstanceOf(FileValidationException.class);
    }

    private static FileAsset uploadInternalPage(FileApplicationService service, SecurityContext context, byte[] bytes) {
        return service.directUpload(new DirectFileUploadCommand(context, "page.png", "image/png",
                (long) bytes.length, null, "INTERNAL_ARTIFACT", "FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE",
                FileVisibility.INTERNAL, FileSensitivityLevel.RESTRICTED, "bounded-page-upload",
                new ByteArrayInputStream(bytes)));
    }

    @Test
    void readsOctetStreamImageContentWhenDetectedTypeIsAllowedForInternalProcessing() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        byte[] png = pngHeader();
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                context,
                "statement.png",
                "application/octet-stream",
                (long) png.length,
                null,
                "SECONDARY_APP_ACCOUNTING_SOURCE",
                "SECONDARY_APP_ACCOUNTING_BOOK",
                "book-1",
                "BANK_STATEMENT_SOURCE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "statement-image-upload-1",
                new ByteArrayInputStream(png)
        ));

        AtomicReference<InternalFileContent> result = new AtomicReference<>();

        assertThatCode(() -> result.set(service.readInternalContent(new ReadInternalFileContentCommand(
                context.tenantId(),
                asset.fileCode(),
                "file-parse-preprocess",
                Set.of("image/png", "image/jpeg", "image/webp")
        ), new io.saasforge.file.application.InternalFileExecutionContext(new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test-execution")))).doesNotThrowAnyException();

        InternalFileContent content = result.get();
        assertThat(content.contentType()).isEqualTo("image/png");
        assertThat(content.bytes()).isEqualTo(png);
    }

    @Test
    void internalFileFenceRequiresATransactionAndLocksOnlyTheExactAppTenantAndActiveRoleWithoutStorageIo() {
        var repository = new RecordingFileRepository();
        var storage = new RecordingObjectStorage();
        var service = newService(repository, storage);
        var context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        var asset = service.directUpload(new DirectFileUploadCommand(context, "template.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                4L, "exact-checksum", "TEMPLATE", "exchange_template_version", "9001", "EXCHANGE_TEMPLATE_SOURCE",
                FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, "exact-template", new ByteArrayInputStream(new byte[] {1,2,3,4})));
        var command = new DescribeInternalFileCommand(context.tenantId(), InternalFileReference.fileCode(asset.fileCode()),
                new ExpectedFileBinding("exchange_template_version", "9001", "EXCHANGE_TEMPLATE_SOURCE"), context.appContext());
        assertThatThrownBy(() -> service.lockInternalFile(command)).hasMessage("Internal file binding lock requires a transaction");
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(service.lockInternalFile(command).checksumSha256()).isEqualTo(asset.checksumSha256());
            assertThatThrownBy(() -> service.lockInternalFile(new DescribeInternalFileCommand(2L, command.reference(), command.expectedBinding(), command.appContext())))
                    .isInstanceOf(FileNotFoundException.class);
            assertThatThrownBy(() -> service.lockInternalFile(new DescribeInternalFileCommand(1L, command.reference(), command.expectedBinding(),
                    new io.saasforge.security.AppContext(2L,"other","Other",1L)))).isInstanceOf(FileAccessDeniedException.class);
            assertThatThrownBy(() -> service.lockInternalFile(new DescribeInternalFileCommand(1L, command.reference(),
                    new ExpectedFileBinding("exchange_template_version", "9002", "EXCHANGE_TEMPLATE_SOURCE"), command.appContext())))
                    .isInstanceOf(FileAccessDeniedException.class);
            assertThat(storage.getObjectKeys).isEmpty();
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void describesInternalFileByCodeWithoutReadingObjectStorage() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                context,
                "guide.pdf",
                "application/pdf",
                7L,
                "checksum-guide",
                "MESSAGE_TEMPLATE_ATTACHMENT",
                "message_template",
                "2001",
                "email_attachment",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "message-template-attachment",
                new ByteArrayInputStream("pdfdata".getBytes(StandardCharsets.UTF_8))
        ));

        InternalFileDescriptor descriptor = service.describeInternalFile(new DescribeInternalFileCommand(context.tenantId(), InternalFileReference.fileCode(asset.fileCode()), new ExpectedFileBinding("message_template", "2001", "email_attachment"), new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)));

        assertThat(descriptor.fileCode()).isEqualTo(asset.fileCode());
        assertThat(descriptor.filename()).isEqualTo("guide.pdf");
        assertThat(descriptor.contentType()).isEqualTo("application/pdf");
        assertThat(descriptor.sizeBytes()).isEqualTo(7L);
        assertThat(descriptor.checksumSha256()).isEqualTo("checksum-guide");
        assertThat(storage.getObjectKeys).isEmpty();
    }

    @Test
    void findsAvailableFileByIdempotencyKeyForSameCreator() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                context,
                "guide.pdf",
                "application/pdf",
                7L,
                "checksum-guide",
                "MESSAGE_TEMPLATE_ATTACHMENT",
                "message_template",
                "2001",
                "email_attachment",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "message-template-attachment",
                new ByteArrayInputStream("pdfdata".getBytes(StandardCharsets.UTF_8))
        ));

        assertThat(service.findAvailableByIdempotencyKey(context, "message-template-attachment"))
                .contains(asset);
    }

    @Test
    void doesNotReuseUnavailableFileByIdempotencyKey() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                context,
                "guide.pdf",
                "application/pdf",
                2048L,
                "sha256-value",
                "MESSAGE_TEMPLATE_ATTACHMENT",
                "message_template",
                "2001",
                "email_attachment",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "message-template-attachment"
        ));

        assertThat(service.findAvailableByIdempotencyKey(context, "message-template-attachment"))
                .isEmpty();
    }

    @Test
    void describesInternalFileById() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                context,
                "report.pdf",
                "application/pdf",
                4L,
                "checksum-report",
                "KYC_REPORT",
                "document_record",
                "DOC-1",
                "document_report",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "kyc-report",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        InternalFileDescriptor descriptor = service.describeInternalFile(new DescribeInternalFileCommand(context.tenantId(), InternalFileReference.fileId(asset.fileId()), new ExpectedFileBinding("document_record", "DOC-1", "document_report"), new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)));

        assertThat(descriptor.fileCode()).isEqualTo(asset.fileCode());
    }

    @Test
    void describeInternalFileRejectsWrongTenant() {
        FileApplicationService service = newService(new RecordingFileRepository(), new RecordingObjectStorage());
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "guide.pdf",
                "application/pdf",
                4L,
                "checksum-guide",
                "MESSAGE_TEMPLATE_ATTACHMENT",
                "message_template",
                "2001",
                "email_attachment",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "message-template-attachment",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        assertThatThrownBy(() -> service.describeInternalFile(new DescribeInternalFileCommand(2L, InternalFileReference.fileCode(asset.fileCode()), new ExpectedFileBinding("message_template", "2001", "email_attachment"), new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)))).isInstanceOf(FileNotFoundException.class);
    }

    @Test
    void describeInternalFileRejectsUnavailableFile() {
        FileApplicationService service = newService(new RecordingFileRepository(), new RecordingObjectStorage());
        PresignedFileUploadResult result = service.createPresignedUpload(new CreatePresignedFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "guide.pdf",
                "application/pdf",
                2048L,
                "sha256-value",
                "MESSAGE_TEMPLATE_ATTACHMENT",
                "message_template",
                "2001",
                "email_attachment",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "message-template-attachment"
        ));

        assertThatThrownBy(() -> service.describeInternalFile(new DescribeInternalFileCommand(1L, InternalFileReference.fileCode(result.fileCode()), new ExpectedFileBinding("message_template", "2001", "email_attachment"), new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)))).isInstanceOf(FileValidationException.class)
                .hasMessageContaining("file is not available");
    }

    @Test
    void describeInternalFileRequiresExpectedActiveBinding() {
        FileApplicationService service = newService(new RecordingFileRepository(), new RecordingObjectStorage());
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "guide.pdf",
                "application/pdf",
                4L,
                "checksum-guide",
                "MESSAGE_TEMPLATE_ATTACHMENT",
                "message_template",
                "2001",
                "email_attachment",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "message-template-attachment",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        assertThatThrownBy(() -> service.describeInternalFile(new DescribeInternalFileCommand(1L, InternalFileReference.fileCode(asset.fileCode()), new ExpectedFileBinding("message_template", "2002", "email_attachment"), new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)))).isInstanceOf(FileAccessDeniedException.class);
    }

    @Test
    void rejectsInternalContentReadWhenContentTypeIsNotAllowed() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset asset = service.directUpload(new DirectFileUploadCommand(
                context,
                "plain.txt",
                "text/plain",
                4L,
                "checksum-2",
                "WORKFLOW_ATTACHMENT",
                "company",
                "1",
                "WORKFLOW_ATTACHMENT",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "text-upload-1",
                new ByteArrayInputStream("text".getBytes(StandardCharsets.UTF_8))
        ));

        assertThatThrownBy(() -> service.readInternalContent(new ReadInternalFileContentCommand(
                context.tenantId(),
                asset.fileCode(),
                "document_template_source",
                Set.of("application/pdf")
        ), new io.saasforge.file.application.InternalFileExecutionContext(new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test-execution"))).isInstanceOf(FileValidationException.class)
                .hasMessageContaining("file content type is not supported");
    }

    @Test
    void internalProcessingRequiresTheExpectedActiveBusinessBinding() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        FileAsset file = service.directUpload(new DirectFileUploadCommand(
                adminContext(Set.of(SecurityRoles.SUPER_ADMIN)),
                "import.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                4L,
                "import-sha",
                "DATA_EXCHANGE_IMPORT",
                "async_job",
                "9002",
                "IMPORT_SOURCE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "import-source",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));

        assertThatThrownBy(() -> service.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                1L,
                file.fileCode(),
                "data-exchange-import",
                Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                new ExpectedFileBinding("async_job", "9001", "IMPORT_SOURCE")
        ), new io.saasforge.file.application.InternalFileExecutionContext(new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test-execution"))).isInstanceOf(FileAccessDeniedException.class);
    }

    @Test
    void internalRetentionDeleteCommitsTombstonesAndUnbindsOnlyRequestedRoles() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService service = newService(repository, storage);
        SecurityContext context = adminContext(Set.of(SecurityRoles.SUPER_ADMIN));
        FileAsset source = service.directUpload(new DirectFileUploadCommand(
                context,
                "import.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                4L,
                "source-sha",
                "DATA_EXCHANGE_IMPORT",
                "async_job",
                "9001",
                "IMPORT_SOURCE",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "import-source",
                new ByteArrayInputStream(new byte[]{1, 2, 3, 4})
        ));
        FileAsset result = service.directUpload(new DirectFileUploadCommand(
                context,
                "export.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                4L,
                "result-sha",
                "DATA_EXCHANGE_EXPORT",
                "async_job",
                "9001",
                "EXPORT_RESULT",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "export-result",
                new ByteArrayInputStream(new byte[]{5, 6, 7, 8})
        ));
        FileAsset retained = service.directUpload(new DirectFileUploadCommand(
                context,
                "keep.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                4L,
                "keep-sha",
                "DATA_EXCHANGE_EXPORT",
                "async_job",
                "9001",
                "KEEP",
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "keep",
                new ByteArrayInputStream(new byte[]{9, 10, 11, 12})
        ));

        service.deleteInternal(new DeleteInternalFilesCommand(
                1L,
                "async_job",
                "9001",
                Set.of("IMPORT_SOURCE", "EXPORT_RESULT"),
                "retention"
        ), new io.saasforge.file.application.InternalFileExecutionContext(new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), "test-execution"));

        assertThat(storage.deletedObjectKeys).isEmpty(); // Committed tombstones are cleaned by File retention, never inside the business transaction.
        assertThat(repository.findActiveBindingsByBizRef(1L, 1L, "async_job", "9001"))
                .singleElement()
                .extracting(FileBinding::fileId)
                .isEqualTo(retained.fileId());
        assertThat(repository.findAssetByCode(1L, source.fileCode()).orElseThrow().status())
                .isEqualTo(FileAssetStatus.DELETED);
        assertThat(repository.findAssetByCode(1L, result.fileCode()).orElseThrow().status())
                .isEqualTo(FileAssetStatus.DELETED);
        assertThat(repository.findAssetByCode(1L, retained.fileCode()).orElseThrow().status())
                .isEqualTo(FileAssetStatus.AVAILABLE);
    }

    private FileApplicationService newService(
            RecordingFileRepository repository,
            RecordingObjectStorage storage
        ) {
        FileProperties properties = new FileProperties();
        properties.setObjectKeyPrefix("test/{tenantCode}");
        properties.setPresignedUploadTtl(Duration.ofMinutes(15));
        properties.setPresignedAccessTtl(Duration.ofMinutes(5));
        return new FileApplicationService(
                repository,
                storage,

               new SequentialIdSupplier(),
                new SequentialFileCodeGenerator(),
                clock,
                properties,
                List.of()
        );
    }

    private static SecurityContext adminContext(Set<String> permissions) {
        Set<String> roles = permissions.contains(SecurityRoles.SUPER_ADMIN)
                ? Set.of(SecurityRoles.SUPER_ADMIN)
                : Set.of("OPERATIONS");
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                roles,
                permissions,
                List.of(),
                "trace-test"
        );
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest is not available", ex);
        }
    }

    private static byte[] pngHeader() {
        return new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47,
                0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D,
                0x49, 0x48, 0x44, 0x52,
                0x00, 0x00, 0x00, 0x01,
                0x00, 0x00, 0x00, 0x01
        };
    }

    private static SecurityContext customerContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 5001L, "Customer", null),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-test"
        );
    }

    private static final class SequentialIdSupplier implements java.util.function.Supplier<Long> {

        private long next = 1000L;

        @Override
        public Long get() {
            return next++;
        }
    }

    private static final class SequentialFileCodeGenerator implements FileCodeGenerator {

        private int next = 1;

        @Override
        public String nextFileCode() {
            return "file_%04d".formatted(next++);
        }
    }

    private static final class RecordingFileRepository implements FileRepository {
        @Override public void lockActiveRole(Long tenant, Long app, String type, String id, String role) {
            throw new AssertionError("Reserved role completion is outside this fixture's exercised contract");
        }
        @Override public List<FileBinding> findOwnedMetadataBindingsByFileId(Long app, Long fileId, String type, String id, String role) {
            return bindings.stream().filter(value -> value.sourceAppId().equals(app) && value.fileId().equals(fileId) && value.matchesRole(type, id, role))
                    .filter(value -> assets.stream().anyMatch(asset -> asset.fileId().equals(fileId) && asset.tenantId().equals(value.tenantId())
                            && asset.deletedAt() == null)).limit(2).toList();
        }

        @Override public List<FileBinding> findOwnedMetadataBindings(Long app, String code, String type, String id, String role) {
            return bindings.stream().filter(value -> value.sourceAppId().equals(app) && value.matchesRole(type,id,role))
                    .filter(value -> assets.stream().anyMatch(asset -> asset.fileId().equals(value.fileId()) && asset.tenantId().equals(value.tenantId())
                            && asset.fileCode().equals(code) && asset.deletedAt() == null)).toList();
        }

        private final List<FileAsset> assets = new ArrayList<>();
        private final List<FileBinding> bindings = new ArrayList<>();
        private boolean staleBusinessReferenceReads;

        @Override
        public void saveAssetForObjectDeletion(FileAsset asset, Long sourceAppId) {
            saveAsset(asset);
        }

        @Override
        public void saveAsset(FileAsset asset) {
            assets.removeIf(value -> value.fileId().equals(asset.fileId()));
            assets.add(asset);
        }

        @Override
        public void saveBinding(FileBinding binding) {
            bindings.removeIf(value -> value.bindingId().equals(binding.bindingId()));
            bindings.add(binding);
        }

        @Override
        public Optional<FileAsset> findAssetByCode(Long tenantId, String fileCode) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId))
                    .filter(asset -> asset.fileCode().equals(fileCode))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetById(Long tenantId, Long fileId) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId))
                    .filter(asset -> asset.fileId().equals(fileId))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetByIdempotencyKey(
                Long tenantId,
                FileActorType createdByType,
                Long createdById,
                String idempotencyKey
        ) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId))
                    .filter(asset -> asset.createdByType() == createdByType)
                    .filter(asset -> asset.createdById().equals(createdById))
                    .filter(asset -> idempotencyKey.equals(asset.idempotencyKey()))
                    .findFirst();
        }

        @Override
        public List<FileBinding> findBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.fileId().equals(fileId))
                    .filter(binding -> binding.unboundAt() == null)
                    .toList();
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            if (staleBusinessReferenceReads) {
                return List.of();
            }
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.bizType().equals(bizType))
                    .filter(binding -> binding.bizId().equals(bizId))
                    .filter(binding -> binding.unboundAt() == null)
                    .toList();
        }

        @Override
        public Optional<FileBinding> findActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.fileId().equals(fileId))
                    .filter(binding -> binding.unboundAt() == null)
                    .filter(binding -> binding.matchesRole(bizType, bizId, bizRole))
                    .findFirst();
        }

        @Override
        public List<FileAsset> findAssetsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return findActiveBindingsByBizRef(tenantId, sourceAppId, bizType, bizId).stream()
                    .flatMap(binding -> assets.stream()
                            .filter(asset -> asset.fileId().equals(binding.fileId())))
                    .toList();
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizTypeBefore(Long tenantId, Long sourceAppId, String bizType, Instant cutoff, Long afterBindingId, int limit) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.bizType().equals(bizType))
                    .filter(binding -> binding.unboundAt() == null)
                    .filter(binding -> !binding.boundAt().isAfter(cutoff))
                    .filter(binding -> afterBindingId == null
                            || binding.bindingId() > afterBindingId)
                    .sorted(java.util.Comparator.comparing(FileBinding::bindingId))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<FileBinding> findBindingsByIds(Long tenantId, Long sourceAppId, Set<Long> bindingIds) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> bindingIds.contains(binding.bindingId()))
                    .filter(binding -> binding.unboundAt() == null)
                    .sorted(java.util.Comparator.comparing(FileBinding::bindingId))
                    .toList();
        }

        @Override public List<FileBinding> findAllActiveBindingsByFileIdForInternalExecution(Long tenantId, Long fileId) {
            return bindings.stream().filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.fileId().equals(fileId)).filter(binding -> binding.unboundAt() == null).toList();
        }

        @Override
        public Optional<FileAsset> findUploadForDiscard(Long tenantId, String fileCode) {
            throw new AssertionError("findUploadForDiscard is outside this fixture's exercised contract");
        }

        @Override
        public Optional<FileBinding> findUploadBindingForDiscard(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId) {
            throw new AssertionError("findUploadBindingForDiscard is outside this fixture's exercised contract");
        }

        @Override
        public List<io.saasforge.file.application.TemporaryFileBindingCandidate> findExpiredActiveBindings(
            Long tenantId, Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff,
            Instant cursorBoundAt,
            Long cursorBindingId,
            int limit
    ) {
            throw new AssertionError("findExpiredActiveBindings is outside this fixture's exercised contract");
        }

        @Override
        public Optional<FileBinding> findBindingByIdForUpdate(Long tenantId, Long sourceAppId, Long bindingId) {
            return bindings.stream().filter(value -> value.tenantId().equals(tenantId) && value.sourceAppId().equals(sourceAppId)
                    && value.bindingId().equals(bindingId)).findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetByIdForUpdate(Long tenantId, Long fileId) {
            return findAssetById(tenantId, fileId);
        }
    }

    private static final class RecordingObjectStorage implements ObjectStoragePort {

        private final List<Integer> boundedReadLimits = new ArrayList<>();
        private boolean supportsBoundedReads;

        @Override public java.io.InputStream openObjectBounded(String objectKey, int maxBytes) {
            if (!supportsBoundedReads) throw new UnsupportedOperationException("bounded test streams are unavailable");
            var object = objects.get(objectKey);
            if (object == null || object.content().length > maxBytes) throw new FileValidationException("bounded stream limit");
            return new ByteArrayInputStream(object.content());
        }

        @Override
        public GetObjectResponse getObjectBounded(String objectKey, int maxBytes) {
            if (!supportsBoundedReads) {
                return ObjectStoragePort.super.getObjectBounded(objectKey, maxBytes);
            }
            boundedReadLimits.add(maxBytes);
            return objects.get(objectKey);
        }

        private final List<PresignedUploadRequest> presignedUploadRequests = new ArrayList<>();
        private final List<PresignedAccessRequest> presignedAccessRequests = new ArrayList<>();
        private final List<PutObjectRequest> putObjectRequests = new ArrayList<>();
        private final List<String> getObjectKeys = new ArrayList<>();
        private final List<String> deletedObjectKeys = new ArrayList<>();
        private final Map<String, GetObjectResponse> objects = new java.util.HashMap<>();
        private ObjectMetadata metadata;
        private boolean failPutObject;

        @Override
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
            presignedUploadRequests.add(request);
            return new PresignedUploadResponse(
                    URI.create("https://storage.local/upload/" + request.fileCode()),
                    "PUT",
                    Map.of("Content-Type", request.contentType()),
                    request.expiresAt()
            );
        }

        @Override
        public void putObject(PutObjectRequest request) {
            putObjectRequests.add(request);
            if (failPutObject) {
                throw new IllegalStateException("putObject failed");
            }
            try {
                byte[] content = request.inputStream().readAllBytes();
                objects.put(request.objectKey(), new GetObjectResponse(
                        request.objectKey(),
                        request.contentType(),
                        request.sizeBytes(),
                        request.checksumSha256(),
                        content
                ));
            } catch (Exception ex) {
                throw new IllegalStateException("failed to record putObject", ex);
            }
        }

        @Override
        public GetObjectResponse getObject(String objectKey) {
            getObjectKeys.add(objectKey);
            GetObjectResponse response = objects.get(objectKey);
            if (response == null) {
                throw new IllegalStateException("object not found: " + objectKey);
            }
            return response;
        }

        @Override
        public ObjectMetadata getObjectMetadata(String objectKey) {
            return metadata;
        }

        @Override
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
            presignedAccessRequests.add(request);
            return new PresignedAccessResponse(
                    URI.create("https://storage.local/access/" + request.fileCode()),
                    "GET",
                    Map.of(),
                    request.expiresAt()
            );
        }

        @Override
        public void deleteObject(String objectKey) {
            deletedObjectKeys.add(objectKey);
            objects.remove(objectKey);
        }
    }
    private static io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownedFileAuthority() {
        var authority = org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        org.mockito.Mockito.when(authority.requireAllowed(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), null, false));
        return authority;
    }

}
