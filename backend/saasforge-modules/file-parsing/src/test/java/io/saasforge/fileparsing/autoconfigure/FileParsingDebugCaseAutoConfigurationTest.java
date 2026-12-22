package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.file.application.FileApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDebugCaseAutoConfigurationTest {
    @Test void installsActualCaseAndDedicatedFilesWithoutAnEnableSwitch() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingDebugCaseAutoConfiguration.class))
                .withBean(io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup.class,() -> mock(io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup.class))
                .withBean(FileParseDebugSourceService.class,() -> mock(FileParseDebugSourceService.class))
                .withBean(io.saasforge.asynctask.port.AsyncJobRepository.class,() -> mock(io.saasforge.asynctask.port.AsyncJobRepository.class))
                .withBean(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class,() -> mock(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class))
                .withBean(io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization.class,() -> mock(io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization.class))
                .withBean(io.saasforge.fileparsing.port.FileParseDebugStagingRepository.class,() -> mock(io.saasforge.fileparsing.port.FileParseDebugStagingRepository.class))
                .withBean(io.saasforge.retention.port.RetentionHoldLookup.class,() -> mock(io.saasforge.retention.port.RetentionHoldLookup.class))
                .withBean(io.saasforge.fileparsing.port.FileParseDebugRetentionRepository.class,() -> mock(io.saasforge.fileparsing.port.FileParseDebugRetentionRepository.class))
                .withBean(FileParseDebugRepository.class,() -> mock(FileParseDebugRepository.class))
                .withBean(io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort.class,() -> mock(io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort.class))
                .withBean(FileApplicationService.class,() -> mock(FileApplicationService.class))
                .withBean(PlatformTransactionManager.class,() -> mock(PlatformTransactionManager.class))
                .withBean(Clock.class,Clock::systemUTC)
                .withBean(tools.jackson.databind.ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new)
                .run(context -> { assertThat(context).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService.class).hasSingleBean(io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor.class).hasSingleBean(io.saasforge.fileparsing.adapter.retention.FileParseDebugExpectedRetentionContributor.class).hasSingleBean(io.saasforge.fileparsing.adapter.retention.FileParseDebugStagingRetentionContributor.class).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugReuseService.class).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugOutputService.class).hasSingleBean(io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.class).hasSingleBean(FileParseDebugCaseService.class).hasSingleBean(FileParseDebugFilePort.class).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService.class);
                    verifyInjectedResumeFence(context);
                    var flowAuthority=context.getBean(io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort.class);
                    var owner=mock(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner.class);
                    var lease=mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease.class);
                    org.mockito.Mockito.when(owner.lease()).thenReturn(lease);
                    org.mockito.Mockito.when(flowAuthority.requireCurrent(lease)).thenThrow(new IllegalStateException("CONTROLLED_FLOW_AUTHORITY_REQUIRED"));
                    org.assertj.core.api.Assertions.assertThatThrownBy(()->context.getBean(io.saasforge.fileparsing.application.debug.FileParseDebugStagingService.class)
                            .reserveFlowOutput(null,owner,io.saasforge.fileparsing.core.debug.FileParseDebugStaging.Role.INPUT_PNG,null)).hasMessage("CONTROLLED_FLOW_AUTHORITY_REQUIRED");
                    org.mockito.Mockito.verify(flowAuthority).requireCurrent(lease);
                });
    }
    private static void verifyInjectedResumeFence(org.springframework.context.ApplicationContext context) {
        var scope=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L);
        var json=new tools.jackson.databind.json.JsonMapper();var frozen=json.createObjectNode();var now=java.time.Instant.parse("2026-10-31T00:00:00Z");
        var run=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run(100L,scope,
                io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE,
                io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState.COMPLETED,"key",
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen),frozen,9L,200L,null,0,0,1,1,0,0,0,0,now,now.plusSeconds(60),now,null,null);
        org.mockito.Mockito.when(context.getBean(FileParseDebugRepository.class).findRun(scope,100L)).thenReturn(java.util.Optional.of(run));
        var calls=context.getBean(io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup.class);
        org.mockito.Mockito.when(calls.hasInflight(scope,100L)).thenReturn(true);
        var current=new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(7L,"tenant","GENERIC","Tenant",0L),
                new io.saasforge.security.AppContext(10L,"app","App",0L),new io.saasforge.security.SecurityActor(
                        io.saasforge.security.PrincipalType.SYS_USER,9L,"User","INTERNAL"),java.util.Set.of(),java.util.Set.of(),java.util.List.of(),"trace").withSessionId(90L);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(io.saasforge.fileparsing.application.debug.FileParseDebugReuseService.class)
                .prepare(current,100L,1024)).hasMessage("DEBUG_REUSE_NATIVE_OUTCOME_UNCONFIRMED");
        org.mockito.Mockito.verify(calls).hasInflight(scope,100L);
    }
}
