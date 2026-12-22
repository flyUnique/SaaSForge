import { describe, expect, it } from 'vitest';

import { DEFAULT_PAGE_QUERY } from '../../../shared/api/pageTypes';
import {
  readExecutionQuery, readResourceQuery, readScheduleQuery, readSnapshotListQuery,
  writeExecutionQuery, writeResourceQuery, writeScheduleQuery, writeSnapshotListQuery
} from './snapshotListQuery';

describe('report workspaces in the URL', () => {
  it('retains independent filters and string ids on all tabs and clears only the reset tab', () => {
    const search = new URLSearchParams('tab=executions&from=menu');
    const reports = { pageNo: 4, pageSize: 50, enabled: false, keyword: '月度 & 实际' };
    const reportDefinitionId = '9007199254740993';
    const executions = {
      ...DEFAULT_PAGE_QUERY, status: 'FAILED', traceId: '123/abc', requesterId: '9007199254740994',
      reportDefinitionId, triggerType: 'MANUAL', createdFrom: '2026-02-28T23:59:59.123456+08:00'
    };
    const snapshots = { ...DEFAULT_PAGE_QUERY, reportDefinitionId, reportVersionId: '901', shared: false };
    writeResourceQuery(search, reports);
    writeScheduleQuery(search, { ...DEFAULT_PAGE_QUERY, reportDefinitionId });
    writeSnapshotListQuery(search, snapshots);
    writeExecutionQuery(search, executions);
    const restored = new URLSearchParams(search.toString());
    expect(readExecutionQuery(restored)).toEqual(executions);
    expect(readResourceQuery(restored)).toEqual(reports);
    expect(readScheduleQuery(restored)).toEqual({ ...DEFAULT_PAGE_QUERY, reportDefinitionId });
    writeExecutionQuery(restored, DEFAULT_PAGE_QUERY);
    expect(readExecutionQuery(restored)).toEqual(DEFAULT_PAGE_QUERY);
    expect(readSnapshotListQuery(restored)).toEqual(snapshots);
    expect(restored.get('tab')).toBe('executions');
    expect(restored.get('from')).toBe('menu');
  });

  it('rejects malformed dates, invalid ids, unattached versions and oversized pagination', () => {
    expect(readSnapshotListQuery(new URLSearchParams({
      snapshotReportDefinitionId: '123.4', snapshotReportVersionId: '901', snapshotPageSize: '101',
      snapshotPageNo: '1e2', snapshotShared: '1', snapshotCreatedFrom: '2026-02-29T09:00:00Z',
      snapshotExportStatus: 'unknown'
    }))).toEqual(DEFAULT_PAGE_QUERY);
    expect(readExecutionQuery(new URLSearchParams({
      executionReportDefinitionId: '-4', executionRequesterId: '0', executionPageNo: '9007199254740993',
      executionStatus: 'pending', executionCreatedTo: '2026-02-28', executionTriggerType: 'UNKNOWN'
    }))).toEqual(DEFAULT_PAGE_QUERY);
  });
});
