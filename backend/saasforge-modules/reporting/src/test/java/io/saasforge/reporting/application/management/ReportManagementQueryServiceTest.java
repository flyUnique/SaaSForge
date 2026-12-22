package io.saasforge.reporting.application.management;

import io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportManagementQueryServiceTest {

    @Test
    void pagesExecutionsWithinTheCurrentTenant() {
        ReportManagementQueryMapper mapper = mock(ReportManagementQueryMapper.class);
        ReportManagementQueryService service = new ReportManagementQueryService(mapper);
        ReportExecutionPageQuery query = new ReportExecutionPageQuery(
                100L, ReportExecutionStatus.SUCCEEDED, ReportTriggerType.SCHEDULED,
                null, null, 1001L, "trace-1", 1, 20);
        when(mapper.pageExecutions(eq(9L), any())).thenReturn(List.of(
                new ReportExecutionPage.Item(501L, 100L, "monthly-sales", "月度销售报表",
                        201L, 700L, 1001L, "zhangsan", "张三",
                        ReportTriggerType.SCHEDULED, ReportExecutionStatus.SUCCEEDED,
                        null, null, Instant.parse("2026-08-23T01:00:00Z"), null, null, 401L, 0L)));
        when(mapper.countExecutions(eq(9L), any())).thenReturn(1L);

        ReportExecutionPage page = service.pageExecutionsForTenant(9L, query);

        assertThat(page.items()).extracting(ReportExecutionPage.Item::id).containsExactly(501L);
        assertThat(page.total()).isEqualTo(1L);
        verify(mapper).pageExecutions(9L, query);
        verify(mapper).countExecutions(9L, query);
    }

    @Test
    void passesSnapshotExportStatusFilterToTenantScopedMapper() {
        ReportManagementQueryMapper mapper = mock(ReportManagementQueryMapper.class);
        ReportManagementQueryService service = new ReportManagementQueryService(mapper);
        ReportSnapshotPageQuery query = new ReportSnapshotPageQuery(
                100L, 201L, true,
                io.saasforge.reporting.domain.export.ReportExportStatus.SUCCEEDED,
                null, null, 0, 20);
        when(mapper.pageSnapshots(eq(9L), eq(query))).thenReturn(List.of());
        when(mapper.countSnapshots(eq(9L), eq(query))).thenReturn(0L);

        service.pageSnapshotsForTenant(9L, query);

        verify(mapper).pageSnapshots(9L, query);
        verify(mapper).countSnapshots(9L, query);
    }
}
