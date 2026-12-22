import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload, ReportDefinitionSummary, ReportVersionDetail } from '../../../entities/reporting/definitionTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';
import { useReportDraft } from './useReportDraft';

describe('useReportDraft', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it('saves an edit made in the same event without using an old render closure', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const saveDraft = vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_id, command) => draftVersion({ definition: command.definition, versionNo: '8' }));
    const { result } = renderHook(() => useReportDraft('101'));
    await waitFor(() => expect(result.current.draft).toBeDefined());
    await act(async () => {
      result.current.updateDefinition((current) => ({ ...current, title: '最新编辑' }));
      await result.current.save();
    });
    expect(saveDraft.mock.calls[0][1].definition.title).toBe('最新编辑');
    expect(result.current.draft).toMatchObject({ dirty: false, definition: { title: '最新编辑' } });
  });

  it('coalesces simultaneous saves instead of sending the same version twice', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const saveDraft = vi.spyOn(reportingApi, 'saveDraft').mockResolvedValue(draftVersion({ versionNo: '8' }));
    const { result } = renderHook(() => useReportDraft('101'));
    await waitFor(() => expect(result.current.draft).toBeDefined());
    act(() => result.current.updateDefinition((current) => ({ ...current, title: '编辑' })));
    await act(async () => { await Promise.all([result.current.save(), result.current.save()]); });
    expect(saveDraft).toHaveBeenCalledTimes(1);
  });

  it('saves newer edits with the returned version before resolving saveLatest', async () => {
    let finishSave!: (version: ReportVersionDetail) => void;
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const saved = vi.spyOn(reportingApi, 'saveDraft').mockImplementationOnce(() => new Promise<ReportVersionDetail>((resolve) => { finishSave = resolve; }))
      .mockImplementationOnce(async (_id, command) => draftVersion({ definition: command.definition, versionNo: '9' }));
    const { result } = renderHook(() => useReportDraft('101'));
    await waitFor(() => expect(result.current.draft).toBeDefined());
    act(() => result.current.updateDefinition((current) => ({ ...current, title: '编辑 A' })));
    let saving!: ReturnType<typeof result.current.saveLatest>;
    act(() => { saving = result.current.saveLatest(); });
    act(() => result.current.updateDefinition((current) => ({ ...current, title: '编辑 B' })));
    await act(async () => { finishSave(draftVersion({ definition: definition('编辑 A'), versionNo: '8' })); await saving; });
    expect(saved.mock.calls[1][1]).toMatchObject({ expectedVersionNo: '8', definition: { title: '编辑 B' } });
    expect(result.current.draft).toMatchObject({ expectedVersionNo: '9', dirty: false, definition: { title: '编辑 B' } });
  });

  it('discards a save response after switching away and back to the same report', async () => {
    let finishSave!: (version: ReportVersionDetail) => void;
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(() => new Promise<ReportVersionDetail>((resolve) => { finishSave = resolve; }));
    const { result, rerender } = renderHook(({ id }) => useReportDraft(id), { initialProps: { id: '101' } });
    await waitFor(() => expect(result.current.draft).toBeDefined());
    act(() => result.current.updateDefinition((current) => ({ ...current, title: '旧编辑' })));
    act(() => { void result.current.save(); });
    rerender({ id: '102' });
    rerender({ id: '101' });
    await waitFor(() => expect(result.current.draft).toBeDefined());
    await act(async () => { finishSave(draftVersion({ definition: definition('旧编辑'), versionNo: '8' })); });
    expect(result.current.draft?.definition.title).toBe('月度销售报表');
  });

  it('keeps local edits and exposes the backend message after a version conflict', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockRejectedValue(new Error('草稿版本已更新，请刷新后重试'));
    const { result } = renderHook(() => useReportDraft('101'));

    await waitFor(() => expect(result.current.draft).toBeDefined());
    act(() => result.current.updateDefinition((definition) => ({ ...definition, title: '本地修改' })));
    await act(async () => { await result.current.save(); });

    expect(result.current.error).toBe('草稿版本已更新，请刷新后重试');
    expect(result.current.draft).toMatchObject({ dirty: true, definition: { title: '本地修改' } });
  });

  it('merges saved version metadata without discarding edits made while saving', async () => {
    let resolveSave!: (version: ReportVersionDetail) => void;
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const saveDraft = vi.spyOn(reportingApi, 'saveDraft').mockImplementationOnce(() => new Promise<ReportVersionDetail>((resolve) => {
      resolveSave = resolve;
    })).mockResolvedValueOnce(draftVersion({
      versionNo: '9', revisionNo: 9, updatedAt: '2026-08-23T00:00:02Z', definition: definition('编辑 B')
    }));
    const { result } = renderHook(() => useReportDraft('101'));

    await waitFor(() => expect(result.current.draft).toBeDefined());
    act(() => result.current.updateDefinition((current) => ({ ...current, title: '编辑 A' })));
    let firstSave!: Promise<ReportVersionDetail | undefined>;
    act(() => { firstSave = result.current.save(); });
    await waitFor(() => expect(result.current.saving).toBe(true));
    act(() => result.current.updateDefinition((current) => ({ ...current, title: '编辑 B' })));

    await act(async () => {
      resolveSave(draftVersion({
        versionNo: '8', revisionNo: 8, updatedAt: '2026-08-23T00:00:01Z', definition: definition('编辑 A')
      }));
      await firstSave;
    });

    expect(result.current.draft).toMatchObject({
      expectedVersionNo: '8', revisionNo: 8, updatedAt: '2026-08-23T00:00:01Z', dirty: true,
      definition: { title: '编辑 B' }
    });

    await act(async () => { await result.current.save(); });
    expect(saveDraft).toHaveBeenLastCalledWith('101', {
      draftVersionId: '201', expectedVersionNo: '8', definition: definition('编辑 B')
    });
  });

  it('updates clean draft metadata from a validated server version', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const { result } = renderHook(() => useReportDraft('101'));

    await waitFor(() => expect(result.current.draft).toBeDefined());

    act(() => result.current.applyServerVersion(draftVersion({
      versionNo: '8',
      revisionNo: 8,
      updatedAt: '2026-08-23T00:00:03Z',
      validation: {
        successful: true,
        definitionContentDigest: 'digest',
        compiledPlanDigest: 'plan',
        dependencies: [],
        issues: [],
        validatedAt: '2026-08-23T00:00:03Z'
      }
    })));

    expect(result.current.draft).toMatchObject({
      expectedVersionNo: '8',
      revisionNo: 8,
      updatedAt: '2026-08-23T00:00:03Z',
      dirty: false
    });
    expect(result.current.validation).toMatchObject({ successful: true, compiledPlanDigest: 'plan' });
  });

  it('loads a published version by report code without requesting a draft', async () => {
    vi.spyOn(reportingApi, 'getDraft');
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary());
    vi.spyOn(reportingApi, 'getPublishedByCode').mockResolvedValue(draftVersion({
      reportDefinitionId: '102',
      versionNo: '9',
      revisionNo: 9,
      status: 'PUBLISHED',
      definition: definition('已发布设计')
    }));
    const { result } = renderHook(() => useReportDraft(undefined, { publishedReportCode: 'monthly-sales' }));

    await waitFor(() => expect(result.current.draft).toBeDefined());

    expect(reportingApi.getPublishedByCode).toHaveBeenCalledWith('monthly-sales');
    expect(reportingApi.getDraft).not.toHaveBeenCalled();
    expect(result.current.draft).toMatchObject({
      reportId: '102',
      expectedVersionNo: '9',
      revisionNo: 9,
      status: 'PUBLISHED',
      dirty: false,
      definition: { title: '已发布设计' }
    });
  });

  it('loads the current published version without creating a draft when the editable draft is missing', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockRejectedValue(new ApiError('validation', 'REPORT_NOT_FOUND', 404, 'REPORT_NOT_FOUND'));
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({ currentDraftVersionId: null, currentPublishedVersionId: '301', versionNo: '4' }));
    vi.spyOn(reportingApi, 'getVersion').mockResolvedValue(draftVersion({
      id: '301',
      status: 'PUBLISHED',
      versionNo: '2',
      revisionNo: 2,
      definition: definition('已发布设计')
    }));
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(draftVersion());

    const { result } = renderHook(() => useReportDraft('101'));

    await waitFor(() => expect(result.current.draft).toBeDefined());

    expect(result.current.draft).toMatchObject({
      reportId: '101',
      draftVersionId: '301',
      status: 'PUBLISHED',
      dirty: false,
      definition: { title: '已发布设计' }
    });
    expect(reportingApi.createDraft).not.toHaveBeenCalled();
  });

  it('creates a new draft from the visible published version only when requested', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockRejectedValue(new ApiError('validation', 'REPORT_NOT_FOUND', 404, 'REPORT_NOT_FOUND'));
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({ currentDraftVersionId: null, currentPublishedVersionId: '301', versionNo: '4' }));
    vi.spyOn(reportingApi, 'getVersion').mockResolvedValue(draftVersion({
      id: '301',
      status: 'PUBLISHED',
      versionNo: '2',
      revisionNo: 2,
      definition: definition('已发布设计')
    }));
    const createdDraft = draftVersion({ id: '401', versionNo: '1', revisionNo: 3, definition: definition('新草稿') });
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(createdDraft);

    const { result } = renderHook(() => useReportDraft('101'));

    await waitFor(() => expect(result.current.draft?.status).toBe('PUBLISHED'));
    await act(async () => { await result.current.createDraftFromCurrentVersion(); });

    expect(reportingApi.createDraft).toHaveBeenCalledWith('101', {
      expectedDefinitionVersionNo: '4',
      sourceVersionId: '301'
    });
    expect(result.current.draft).toMatchObject({
      draftVersionId: '401',
      status: 'DRAFT',
      dirty: false,
      definition: { title: '新草稿' }
    });
  });

  it('does not create another draft when the report already has an editable draft', async () => {
    vi.spyOn(reportingApi, 'getDraft');
    vi.spyOn(reportingApi, 'getPublishedByCode').mockResolvedValue(draftVersion({
      id: '301',
      status: 'PUBLISHED',
      reportDefinitionId: '101',
      versionNo: '2',
      revisionNo: 2,
      definition: definition('已发布设计')
    }));
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({ currentDraftVersionId: '401', currentPublishedVersionId: '301', versionNo: '5' }));
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(draftVersion({ id: '402' }));

    const { result } = renderHook(() => useReportDraft(undefined, { publishedReportCode: 'monthly-sales' }));

    await waitFor(() => expect(result.current.draft?.status).toBe('PUBLISHED'));

    expect(result.current.canCreateDraftFromCurrentVersion).toBe(false);
    await act(async () => { await result.current.createDraftFromCurrentVersion(); });

    expect(reportingApi.createDraft).not.toHaveBeenCalled();
    expect(result.current.error).toBe('当前报表已有编辑草稿，请从设计入口继续编辑。');
  });
});

function draftVersion(overrides: Partial<ReportVersionDetail> = {}): ReportVersionDetail {
  return {
    id: '201', reportDefinitionId: '101', revisionNo: 7, status: 'DRAFT', definitionContentDigest: 'digest',
    validation: null, versionNo: '7', createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z',
    definition: definition(), ...overrides
  };
}

function reportSummary(overrides: Partial<ReportDefinitionSummary> = {}): ReportDefinitionSummary {
  return {
    id: '101',
    code: 'monthly-sales',
    name: '月度销售报表',
    enabled: true,
    currentDraftVersionId: null,
    currentPublishedVersionId: '301',
    versionNo: '4',
    createdAt: '2026-08-22T00:00:00Z',
    updatedAt: '2026-08-23T00:00:00Z',
    ...overrides
  };
}

function definition(title = '月度销售报表'): ReportDefinitionPayload {
  return {
    schemaVersion: 1, title, parameters: [], datasets: [], workbook: { sheets: [] }, resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'Asia/Shanghai', locale: 'zh-CN'
  };
}
