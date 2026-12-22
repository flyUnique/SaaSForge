package io.saasforge.app.file.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.CreatePresignedFileUploadCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessUrlResult;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.PresignedFileUploadResult;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = FileController.class,
        properties = {
                "saasforge.auth.token-secret=file-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class FileWebMvcTest extends AbstractWebMvcSliceTest {

    private static final String REMOVED_ADMIN_API_PREFIX = "/" + "admin-api";
    private static final String REMOVED_MINIAPP_API_PREFIX = "/" + "miniapp-api";

    @MockitoBean
    private FileApplicationService fileApplicationService;

    @Test
    void createsAdminPresignedUploadWithCurrentSecurityContext() throws Exception {
        when(fileApplicationService.createPresignedUpload(any()))
                .thenReturn(new PresignedFileUploadResult(
                        "file_0001",
                        "PUT",
                        URI.create("https://storage.local/upload/file_0001"),
                        Map.of("Content-Type", "application/pdf"),
                        Instant.parse("2026-07-08T00:15:00Z"),
                        2048L
                ));

        mockMvc.perform(post("/api/v1/files/presigned-uploads")
                        .header("Authorization", bearer(fileAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "filename": "passport.pdf",
                                  "contentType": "application/pdf",
                                  "sizeBytes": 2048,
                                  "checksumSha256": "sha256",
                                  "filePurpose": "KYC_IDENTITY",
                                  "bizType": "document_case",
                                  "bizId": "kyc_001",
                                  "bizRole": "identity_document",
                                  "visibility": "COMPLIANCE",
                                  "sensitivityLevel": "RESTRICTED",
                                  "idempotencyKey": "idem-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.fileCode").value("file_0001"))
                .andExpect(jsonPath("$.data.uploadMethod").value("PUT"))
                .andExpect(jsonPath("$.data.maxSizeBytes").value("2048"));

        ArgumentCaptor<CreatePresignedFileUploadCommand> captor =
                ArgumentCaptor.forClass(CreatePresignedFileUploadCommand.class);
        verify(fileApplicationService).createPresignedUpload(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().filename()).isEqualTo("passport.pdf");
    }

    @Test
    void listsMiniappFilesUsingCurrentCustomerContext() throws Exception {
        when(fileApplicationService.listByBizRef(any(), any(), any()))
                .thenReturn(List.of(fileAsset()));

        mockMvc.perform(get("/api/v1/files")
                        .header("Authorization", bearer(fileCustomerContext()))
                        .param("bizType", "document_case")
                        .param("bizId", "kyc_001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].fileCode").value("file_0002"))
                .andExpect(jsonPath("$.data[0].sizeBytes").value("4096"));

        verify(fileApplicationService).listByBizRef(
                any(SecurityContext.class),
                eq("document_case"),
                eq("kyc_001")
        );
    }

    @Test
    void listsAdminFilesByBusinessReferenceAndRole() throws Exception {
        when(fileApplicationService.listByBizRefAndRole(any(), any(), any(), any()))
                .thenReturn(List.of(fileAsset()));

        mockMvc.perform(get("/api/v1/files")
                        .header("Authorization", bearer(fileAdminContext()))
                        .param("bizType", "message_template")
                        .param("bizId", "1002")
                        .param("bizRole", "email_signature_image"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].fileCode").value("file_0002"));

        verify(fileApplicationService).listByBizRefAndRole(
                any(SecurityContext.class),
                eq("message_template"),
                eq("1002"),
                eq("email_signature_image")
        );
    }

    @Test
    void customerPresignedUploadUsesDescriptiveDefaults() throws Exception {
        when(fileApplicationService.createPresignedUpload(any()))
                .thenReturn(new PresignedFileUploadResult(
                        "file_0003",
                        "PUT",
                        URI.create("https://storage.local/upload/file_0003"),
                        Map.of("Content-Type", "application/pdf"),
                        Instant.parse("2026-07-08T00:15:00Z"),
                        100L
                ));

        mockMvc.perform(post("/api/v1/files/presigned-uploads")
                        .header("Authorization", bearer(fileCustomerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "filename": "identity.pdf",
                                  "contentType": "application/pdf",
                                  "sizeBytes": 100,
                                  "filePurpose": "KYC_IDENTITY",
                                  "bizType": "document_case",
                                  "bizId": "kyc_001",
                                  "bizRole": "identity_document"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileCode").value("file_0003"));

        ArgumentCaptor<CreatePresignedFileUploadCommand> captor =
                ArgumentCaptor.forClass(CreatePresignedFileUploadCommand.class);
        verify(fileApplicationService).createPresignedUpload(captor.capture());
        assertThat(captor.getValue().visibility()).isEqualTo(FileVisibility.INTERNAL);
        assertThat(captor.getValue().sensitivityLevel()).isEqualTo(FileSensitivityLevel.NORMAL);
    }

    @Test
    void customerPresignedUploadAcceptsExplicitDescriptiveVisibility() throws Exception {
        when(fileApplicationService.createPresignedUpload(any())).thenReturn(new PresignedFileUploadResult("file-3", "PUT", URI.create("https://storage.local/upload"), Map.of(), Instant.now(), 100L));
        mockMvc.perform(post("/api/v1/files/presigned-uploads")
                        .header("Authorization", bearer(fileCustomerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "filename": "identity.pdf",
                                  "contentType": "application/pdf",
                                  "sizeBytes": 100,
                                  "filePurpose": "KYC_IDENTITY",
                                  "bizType": "document_case",
                                  "bizId": "kyc_001",
                                  "bizRole": "identity_document",
                                  "visibility": "COMPLIANCE"
                                }
                                """))
                .andExpect(status().isOk());
        var captor = ArgumentCaptor.forClass(CreatePresignedFileUploadCommand.class);
        verify(fileApplicationService).createPresignedUpload(captor.capture());
        assertThat(captor.getValue().visibility()).isEqualTo(FileVisibility.COMPLIANCE);
    }

    @Test
    void adminDirectUploadAcceptsPublicProductImage() throws Exception {
        when(fileApplicationService.directUpload(any()))
                .thenReturn(fileAsset());

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "cover.png",
                MediaType.IMAGE_PNG_VALUE,
                "cover".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/files/direct-upload")
                        .file(file)
                        .header("Authorization", bearer(fileAdminContext()))
                        .param("filePurpose", "CATALOG_PRODUCT_IMAGE")
                        .param("bizType", "CATALOG_SERVICE_ITEM")
                        .param("bizId", "draft")
                        .param("bizRole", "COVER_IMAGE")
                        .param("visibility", "PUBLIC")
                        .param("sensitivityLevel", "NORMAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.fileCode").value("file_0002"));

        ArgumentCaptor<DirectFileUploadCommand> captor =
                ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(fileApplicationService).directUpload(captor.capture());
        assertThat(captor.getValue().visibility().name()).isEqualTo("PUBLIC");
        assertThat(captor.getValue().sensitivityLevel()).isEqualTo(FileSensitivityLevel.NORMAL);
        assertThat(captor.getValue().bizType()).isEqualTo("CATALOG_SERVICE_ITEM");
        assertThat(captor.getValue().bizId()).isEqualTo("draft");
    }

    @Test
    void directUploadNormalizesJpgImageContentTypeBeforePersisting() throws Exception {
        when(fileApplicationService.directUpload(any()))
                .thenReturn(fileAsset());

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "statement.jpg",
                "image/jpg",
                "jpeg".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/files/direct-upload")
                        .file(file)
                        .header("Authorization", bearer(fileAdminContext()))
                        .param("filePurpose", "SECONDARY_APP_ACCOUNTING_SOURCE")
                        .param("bizType", "SECONDARY_APP_ACCOUNTING_BOOK")
                        .param("bizId", "book-1")
                        .param("bizRole", "BANK_STATEMENT_SOURCE")
                        .param("visibility", "INTERNAL")
                        .param("sensitivityLevel", "INTERNAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<DirectFileUploadCommand> captor =
                ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(fileApplicationService).directUpload(captor.capture());
        assertThat(captor.getValue().contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void directUploadUsesRequestedFilenameWhenMultipartFilenameIsMissing() throws Exception {
        when(fileApplicationService.directUpload(any()))
                .thenReturn(fileAsset());

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "",
                MediaType.APPLICATION_PDF_VALUE,
                "proof".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/files/direct-upload")
                        .file(file)
                        .header("Authorization", bearer(fileCustomerContext()))
                        .param("filename", "payment-proof.pdf")
                        .param("filePurpose", "PAYMENT_PROOF")
                        .param("bizType", "BILLING_INVOICE")
                        .param("bizId", "invoice_001")
                        .param("bizRole", "PAYMENT_PROOF"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<DirectFileUploadCommand> captor =
                ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(fileApplicationService).directUpload(captor.capture());
        assertThat(captor.getValue().filename()).isEqualTo("payment-proof.pdf");
        assertThat(captor.getValue().visibility()).isEqualTo(FileVisibility.INTERNAL);
        assertThat(captor.getValue().sensitivityLevel()).isEqualTo(FileSensitivityLevel.NORMAL);
    }

    @Test
    void customerWithoutFilePermissionsReadsMetadataWithTrustedScope() throws Exception {
        when(fileApplicationService.getByCode(any(), eq("file_0002"))).thenReturn(fileAsset());
        mockMvc.perform(get("/api/v1/files/file_0002")
                        .header("Authorization", bearer(fileCustomerContext())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fileCode").value("file_0002"));
        var context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(fileApplicationService).getByCode(context.capture(), eq("file_0002"));
        assertThat(context.getValue().tenantId()).isEqualTo(1L);
        assertThat(context.getValue().appId()).isEqualTo(1L);
        assertThat(context.getValue().permissionCodes()).isEmpty();
    }

    @Test
    void anonymousFileRequestsStillRequireLogin() throws Exception {
        mockMvc.perform(get("/api/v1/files/file_0002")).andExpect(status().isUnauthorized());
    }

    @Test
    void accessUrlDelegatesBusinessReferenceToFileApplicationServiceWithDefaultPreviewAction() throws Exception {
        when(fileApplicationService.createAccessUrl(any()))
                .thenReturn(new FileAccessUrlResult(
                        "preview-pdf-1",
                        FileAccessAction.PREVIEW,
                        URI.create("https://storage.local/access/preview-pdf-1"),
                        "GET",
                        Map.of("X-Signed", "token"),
                        Instant.parse("2026-08-12T08:00:00Z"),
                        MediaType.APPLICATION_PDF_VALUE,
                        "preview.pdf"
                ));

        mockMvc.perform(post("/api/v1/files/preview-pdf-1/access-urls")
                        .header("Authorization", bearer(fileAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bizType": "CONTRACT_TEMPLATE_PREVIEW",
                                  "bizId": "ctpa-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileCode").value("preview-pdf-1"))
                .andExpect(jsonPath("$.data.action").value("PREVIEW"))
                .andExpect(jsonPath("$.data.method").value("GET"))
                .andExpect(jsonPath("$.data.url").value("https://storage.local/access/preview-pdf-1"));

        ArgumentCaptor<CreateFileAccessUrlCommand> captor =
                ArgumentCaptor.forClass(CreateFileAccessUrlCommand.class);
        verify(fileApplicationService).createAccessUrl(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().fileCode()).isEqualTo("preview-pdf-1");
        assertThat(captor.getValue().action()).isEqualTo(FileAccessAction.PREVIEW);
        assertThat(captor.getValue().bizType()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW");
        assertThat(captor.getValue().bizId())
                .isEqualTo("ctpa-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
    }

    @Test
    void oldApiRoutesReturnNotFoundAfterDirectCutover() throws Exception {
        mockMvc.perform(post(REMOVED_ADMIN_API_PREFIX + "/auth/login"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(REMOVED_ADMIN_API_PREFIX + "/files"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(REMOVED_MINIAPP_API_PREFIX + "/files"))
                .andExpect(status().isNotFound());
    }

    private static SecurityContext fileAdminContext() {
        return new SecurityContext(
                tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-test"
        );
    }

    private static SecurityContext fileCustomerContext() {
        return new SecurityContext(
                tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 5001L, "Customer", null),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-test"
        );
    }

    private static TenantContext tenantContext() {
        return new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L);
    }

    private static FileAsset fileAsset() {
        return new FileAsset(
                1002L,
                1L,
                "file_0002",
                "identity.jpg",
                "image/jpeg",
                "jpg",
                4096L,
                null,
                "minio",
                "saasforge",
                "platform-default/file_0002.jpg",
                null,
                FileUploadMode.DIRECT,
                null,
                null,
                "idem-2",
                FileAssetStatus.AVAILABLE,
                FileSensitivityLevel.RESTRICTED,
                FileActorType.CUSTOMER,
                5001L,
                Instant.parse("2026-07-08T00:00:00Z"),
                Instant.parse("2026-07-08T00:00:00Z"),
                null,
                0L
        );
    }
}
