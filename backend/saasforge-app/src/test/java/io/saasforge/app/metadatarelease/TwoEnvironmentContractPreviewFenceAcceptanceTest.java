package io.saasforge.app.metadatarelease;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.contract.adapter.pdf.LocalContractPdfConversionPort;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Genuine native PDF conversion with actual persisted session revocation before private file/proof writes. */
@Testcontainers
class TwoEnvironmentContractPreviewFenceAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test void revocationDuringNativeConversionStopsFileAndProofWrites() throws Exception {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE,TARGET,List.of(ConversionConfiguration.class),Map.of())) {
            var source = TwoEnvironmentContractNativeAcceptanceTest.createPublishedSource(fixture,fixture.source.appId,fixture.target.appId,"Native fence");
            TwoEnvironmentContractNativeAcceptanceTest.createSigningIdentities(fixture.target,source.targetApp(),source.label());
            var original = fixture.source.access(source.sourceApp(),1L);
            var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("CONTRACT_TEMPLATE","APP",original.appCode(),null,"NATIVE_CONTRACT"),source.version().id(),"contract")),
                    "contract-preview-session-fence",source.sourceApp(),source.targetApp());
            var installation = fixture.bindAll(promotion,source.sourceApp(),source.targetApp());
            assertThat(fixture.target.prepare(installation,source.targetApp())).isEqualTo(InstallationState.PREVIEW_REQUIRED);
            var rows = fixture.target.jdbc.queryForList("""
                    select r.id, r.async_job_id from contract_installation_preview_request r
                    join contract_template_installation_candidate c on c.app_id=r.app_id and c.version_id=r.candidate_version_id
                    where r.app_id=? and c.installation_id=? and r.purpose='INSTALL'
                    """,source.targetApp(),installation);
            assertThat(rows).hasSize(1);
            Long request = ((Number)rows.getFirst().get("id")).longValue();
            Long jobId = ((Number)rows.getFirst().get("async_job_id")).longValue();
            var conversion = fixture.target.bean(ObservedConversion.class);
            conversion.afterConvert.set(() -> fixture.target.bean(RefreshSessionService.class).revokeByPrincipal(1L,
                    PrincipalType.SYS_USER,1L,RefreshClientType.ADMIN_WEB,"native-acceptance-"+source.targetApp(),"revoked-during-native-conversion"));
            fixture.target.bean(AsyncJobWorker.class).runById(jobId);
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                    assertThat(fixture.target.bean(AsyncJobRepository.class).findById(1L,source.targetApp(),jobId).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED));
            var job = fixture.target.bean(AsyncJobRepository.class).findById(1L,source.targetApp(),jobId).orElseThrow();
            assertThat(job.lastError()).contains("CONTRACT_INSTALLATION_PREVIEW_CHANGED");
            assertThat(conversion.completed).hasValue(1);
            assertThat(fixture.target.jdbc.queryForObject("select count(*) from contract_installation_preview_proof where app_id=? and request_id=?",Long.class,source.targetApp(),request)).isZero();
            assertThat(fixture.target.jdbc.queryForObject("select count(*) from file_binding where source_app_id=? and biz_type='CONTRACT_INSTALLATION_PREVIEW' and biz_id=?",Long.class,source.targetApp(),request.toString())).isZero();
            assertThat(fixture.target.jdbc.queryForObject("select count(*) from contract_template_change_log where app_id=? and action in ('PUBLISH','RESTORE_PUBLISHED','WITHDRAW')",Long.class,source.targetApp())).isZero();
            assertThat(fixture.target.jdbc.queryForObject("select count(*) from metadata_release_application where app_id=?",Long.class,source.targetApp())).isZero();
        }
    }

    @TestConfiguration(proxyBeanMethods=false)
    static class ConversionConfiguration {
        @Bean @Primary ObservedConversion observedConversion(PdfDocumentInspectionPort inspection) { return new ObservedConversion(inspection); }
    }
    static final class ObservedConversion implements ContractPdfConversionPort {
        final AtomicReference<Runnable> afterConvert = new AtomicReference<>();
        final AtomicInteger completed = new AtomicInteger();
        private final ContractPdfConversionPort delegate;
        ObservedConversion(PdfDocumentInspectionPort inspection) { delegate = new LocalContractPdfConversionPort(inspection); }
        @Override public ContractPdfDocument convert(SecurityContext context,Long jobId,SourceDocument source,List<KeywordQuery> keywords,PhaseObserver observer) {
            var result = delegate.convert(context,jobId,source,keywords,observer);
            completed.incrementAndGet();var hook=afterConvert.getAndSet(null);if(hook!=null) hook.run();return result;
        }
    }
}
