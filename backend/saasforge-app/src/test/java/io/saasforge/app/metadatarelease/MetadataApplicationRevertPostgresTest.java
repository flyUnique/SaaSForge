package io.saasforge.app.metadatarelease;

import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataApplicationRevertPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired ReportDefinitionApplicationService reports;
    @Autowired io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService taskDefinitions;
    @Autowired io.saasforge.reporting.application.execution.ReportExecutionApplicationService executions;
    @Autowired io.saasforge.reporting.application.schedule.ReportScheduleApplicationService schedules;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {1, 2})
    void rollbackWithdrawsOnlyTheNativeVersionsAllocatedByTheApplication(long appId) {
        var fixture = install(appId, 100_030_000L + appId * 10_000, "native_revert_withdrawal_" + appId);
        var receipt = apply(fixture, "native-revert-withdrawal-" + appId);
        var preview = applications.previewRevert(access(appId), receipt.id());
        applications.revert(access(appId), receipt.id(), confirm(preview, "native-withdrawal-" + appId));

        assertThat(datasets.findPinnedAggregate(appId, receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion().versionId()).orElseThrow().status().name())
                .isEqualTo("WITHDRAWN");
        assertThat(metrics.findPinnedMetric(appId, receiptItem(receipt, "BI_METRIC_VERSION").nativeVersion().versionId()).orElseThrow().status().name())
                .isEqualTo("WITHDRAWN");
        assertThat(versions.findById(appId, receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow().status().name())
                .isEqualTo("WITHDRAWN");
        assertThat(jdbc.queryForObject("select count(*) from bi_native_publication_withdrawal where app_id=? and version_id in (?,?)",
                Integer.class, appId, receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion().versionId(), receiptItem(receipt, "BI_METRIC_VERSION").nativeVersion().versionId()))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from report_native_publication_withdrawal where app_id=? and version_id=?",
                Integer.class, appId, receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId())).isEqualTo(1);
        assertThat(versions.findInstalled(appId, fixture.installationId(), fixture.versionIds()[3]).orElseThrow().status().name())
                .isEqualTo("SEALED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {1, 2})
    void rollbackOfReusePreservesThePreviouslyPublishedNativeVersions(long appId) {
        var fixture = install(appId, 100_060_000L + appId * 10_000, "native_revert_reuse_" + appId);
        var original = apply(fixture, "native-reuse-original-" + appId);
        var reuse = apply(fixture, "native-reuse-repeat-" + appId);
        assertThat(reuse.items()).allMatch(item -> item.plan().action().reusesVersion());
        var preview = applications.previewRevert(access(appId), reuse.id());
        applications.revert(access(appId), reuse.id(), confirm(preview, "native-reuse-revert-" + appId));
        assertThat(datasets.findPinnedAggregate(appId, receiptItem(original, "BI_DATASET_VERSION").nativeVersion().versionId()).orElseThrow().status().name())
                .isEqualTo("PUBLISHED");
        assertThat(metrics.findPinnedMetric(appId, receiptItem(original, "BI_METRIC_VERSION").nativeVersion().versionId()).orElseThrow().status().name())
                .isEqualTo("PUBLISHED");
        assertThat(versions.findById(appId, receiptItem(original, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow().status().name())
                .isEqualTo("PUBLISHED");
        assertThat(definitions.findById(appId, fixture.reportId()).orElseThrow().currentPublishedVersionId())
                .isEqualTo(receiptItem(original, "REPORT_VERSION").nativeVersion().versionId());
        assertThat(jdbc.queryForObject("select count(*) from bi_native_publication_withdrawal where app_id=? and version_id in (?,?)",
                Integer.class, appId, receiptItem(original, "BI_DATASET_VERSION").nativeVersion().versionId(), receiptItem(original, "BI_METRIC_VERSION").nativeVersion().versionId()))
                .isZero();
    }

    @Test
    void restoresFirstApplicationAndLeavesSealsAndHistoryIntact() {
        var fixture=install(1,97_000_000L,"formal_revert");
        var receipt=apply(fixture,"revert-test");
        var preview=applications.previewRevert(access(1),receipt.id());
        var reverted=applications.revert(access(1),receipt.id(),confirm(preview,"revert"));
        assertThat(reverted.revertsApplicationId()).isEqualTo(receipt.id());
        assertThat(reverted.items().stream().filter(i -> !i.plan().action().reusesVersion())).allMatch(i -> ((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead)i.after()).stateJson().contains("\"currentPublishedVersionId\":null")
                && ((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead)i.after()).stateJson().contains("\"enabled\":false"));
        assertThat(applications.history(access(1),fixture.installationId(),1,20,null).total()).isEqualTo(2);
        assertThat(versions.findInstalled(1L,fixture.installationId(),fixture.versionIds()[3])).isPresent();
        assertThatThrownBy(() -> applications.previewRevert(access(1),receipt.id())).hasMessageContaining("ALREADY_REVERTED");
    }

    @Test
    void independentNativeConsumerBlocksRevertEvenWhenItsDefinitionIsDisabled() {
        var fixture=install(1,97_010_000L,"formal_consumer");
        var receipt=apply(fixture,"consumer-test");
        var nativeVersion=versions.findById(1L,receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow();
        var local=reports.create(context(1),new ReportDefinitionApplicationService.CreateReportCommand(
                "local_formal_consumer","Local consumer",null,nativeVersion.payload()));
        var draft=reports.currentDraft(context(1),local.id());
        var validated=reports.validate(context(1),new ReportDefinitionApplicationService.ValidateReportCommand(local.id(),draft.id(),draft.versionNo()));
        reports.publish(context(1),new ReportDefinitionApplicationService.PublishReportCommand(local.id(),validated.versionNo()));
        jdbc.update("update report_definition set enabled=false where app_id=1 and id=?",local.id());
        assertThat(dependencies.findPublishedConsumers(1L, "BI_DATASET_VERSION", receiptItem(receipt, "BI_DATASET_VERSION").nativeVersion().versionId(), 100))
                .extracting(io.saasforge.reporting.application.port.ReportVersionDependencyRepository.Consumer::definitionId).contains(local.id());
        assertThatThrownBy(() -> applications.previewRevert(access(1),receipt.id())).hasMessageContaining("正式版本仍被使用");
        assertThat(definitions.findById(1L,fixture.reportId()).orElseThrow().enabled()).isTrue();
    }
    @Test
    void runningRequestAndEnabledFixedSchedulePreventDisablingTheirNativeDependencies() {
        var fixture = install(1, 97_020_000L, "formal_inflight");
        var receipt = apply(fixture, "inflight-test");
        var execution = executions.submit(context(1),
                new io.saasforge.reporting.application.execution.ReportExecutionApplicationService.SubmitReportCommand(
                        "formal_inflight", null, java.util.Map.of(), "formal-inflight", io.saasforge.reporting.domain.execution.ReportTriggerType.API));
        assertThatThrownBy(() -> applications.previewRevert(access(1), receipt.id()))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        e -> assertThat(e.details().toString()).contains("EXECUTION", execution.id().toString()));
        executions.cancel(context(1), execution.id());
        taskDefinitions.registerGlobalCodeDefinitions();
        var schedule = schedules.create(context(1),
                new io.saasforge.reporting.application.schedule.CreateReportScheduleCommand(
                        fixture.reportId(), receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId(), "Formal fixed schedule",
                        "0 0 0 * * ?", "UTC", java.util.Map.of(), new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                        new tools.jackson.databind.json.JsonMapper().createObjectNode(), true));
        assertThatThrownBy(() -> applications.previewRevert(access(1), receipt.id()))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        e -> assertThat(e.details().toString()).contains("SCHEDULE", schedule.id().toString()));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "1,bi_dataset", "2,bi_metric", "3,report_definition"
    })
    void archivedVersionExecutionBlocksRestoringDisabledResource(int resourceIndex, String table) {
        var fixture = install(1, 97_040_000L + resourceIndex * 10_000L, "formal_old_" + resourceIndex);
        var first = apply(fixture, "old-first-" + resourceIndex);
        var oldReport = receiptItem(first, "REPORT_VERSION").nativeVersion().versionId();
        // Prepare the legitimate pre-application state: a disabled stable resource with published history.
        if (resourceIndex == 3) {
            var definition = definitions.findById(1L, fixture.reportId()).orElseThrow();
            reports.archive(context(1), new ReportDefinitionApplicationService.ArchiveReportCommand(
                    definition.id(), definition.versionNo()));
        } else {
            jdbc.update("update " + table + " set enabled=false where app_id=1 and id=?",
                    receiptItem(first, java.util.List.of("EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION").get(resourceIndex)).nativeVersion().resourceId());
        }
        var second = apply(fixture, "old-second-" + resourceIndex);
        assertThat(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead)receiptItem(second, java.util.List.of("EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION").get(resourceIndex)).before()).stateJson()).contains("\"enabled\":false");
        assertThat(receiptItem(second, java.util.List.of("EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION").get(resourceIndex)).nativeVersion().versionId())
                .isNotEqualTo(receiptItem(first, java.util.List.of("EXCHANGE_QUERY_VERSION", "BI_DATASET_VERSION", "BI_METRIC_VERSION", "REPORT_VERSION").get(resourceIndex)).nativeVersion().versionId());
        taskDefinitions.registerGlobalCodeDefinitions();
        var pinnedSchedule = schedules.create(context(1),
                new io.saasforge.reporting.application.schedule.CreateReportScheduleCommand(
                        fixture.reportId(), oldReport, "Pinned history", "0 0 0 * * ?", "UTC", java.util.Map.of(),
                        new tools.jackson.databind.json.JsonMapper().createObjectNode(),
                        new tools.jackson.databind.json.JsonMapper().createObjectNode(), false));
        var execution = executions.submitScheduled(context(1), pinnedSchedule,
                new io.saasforge.reporting.application.execution.ReportExecutionApplicationService.SubmitReportCommand(
                        "formal_old_" + resourceIndex, null, java.util.Map.of(),
                        "schedule:" + pinnedSchedule.id() + ":" + (90_000L + resourceIndex),
                        io.saasforge.reporting.domain.execution.ReportTriggerType.SCHEDULED));
        assertThatThrownBy(() -> applications.previewRevert(access(1), second.id()))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                        error -> assertThat(error.details().toString()).contains("EXECUTION", execution.id().toString()));
        executions.cancel(context(1), execution.id());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {1, 2})
    void samePublishedQueryCandidateCannotFabricateAnotherPublicationAfterItsHeadIsDisabled(long appId) {
        var fixture = install(appId, 100_130_000L + appId * 10_000, "disabled_replay_" + appId);
        var original = apply(fixture, "disabled-original-" + appId);
        var query = receiptItem(original, "EXCHANGE_QUERY_VERSION");
        long count = jdbc.queryForObject("select count(*) from exchange_query_version where query_id=?", Long.class,
                query.nativeVersion().resourceId());
        jdbc.update("update exchange_query set enabled=false where app_id=? and id=?", appId, query.nativeVersion().resourceId());
        var preview = applications.previewApply(access(appId), fixture.installationId());
        assertThat(preview.items().stream().filter(item -> "EXCHANGE_QUERY_VERSION".equals(item.key().resourceType())).findFirst().orElseThrow().action())
                .isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.BLOCKED);
        assertThat(jdbc.queryForObject("select count(*) from exchange_query_version where query_id=?", Long.class,
                query.nativeVersion().resourceId())).isEqualTo(count);
        assertThat(queries.findAppShared(appId, query.nativeVersion().resourceId()).orElseThrow().enabled()).isFalse();
    }

    @Test
    void consumerPublicationAndRevertSerializeOnActualDependencyRows() throws Exception {
        var fixture = install(1, 97_030_000L, "formal_race");
        var receipt = apply(fixture, "race-test");
        var preview = applications.previewRevert(access(1), receipt.id());
        var nativeVersion = versions.findById(1L, receiptItem(receipt, "REPORT_VERSION").nativeVersion().versionId()).orElseThrow();
        var local = reports.create(context(1), new ReportDefinitionApplicationService.CreateReportCommand(
                "local_formal_race", "Concurrent consumer", null, nativeVersion.payload()));
        var draft = reports.currentDraft(context(1), local.id());
        var validated = reports.validate(context(1), new ReportDefinitionApplicationService.ValidateReportCommand(local.id(), draft.id(), draft.versionNo()));
        var published = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var caller = context(1);
        var access = access(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var writer = executor.submit(() -> transactions.execute(status -> {
                var version = reports.publish(caller, new ReportDefinitionApplicationService.PublishReportCommand(local.id(), validated.versionNo()));
                published.countDown();
                try { if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("test writer timeout"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                return version;
            }));
            try {
                assertThat(published.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var reverting = executor.submit(() -> applications.revert(access, receipt.id(), confirm(preview, "concurrent-revert")));
                assertThatThrownBy(() -> reverting.get(250, java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
                release.countDown();
                assertThat(writer.get(5, java.util.concurrent.TimeUnit.SECONDS)).isNotNull();
                assertThatThrownBy(() -> reverting.get(5, java.util.concurrent.TimeUnit.SECONDS))
                        .hasRootCauseInstanceOf(io.saasforge.error.ApplicationException.class)
                        .hasStackTraceContaining("正式版本仍被使用");
                assertThat(definitions.findById(1L, fixture.reportId()).orElseThrow().enabled()).isTrue();
            } finally { release.countDown(); }
        }
    }

}
