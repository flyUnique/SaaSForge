import { useCallback, useEffect, useRef, useState } from 'react';

import type {
  ReportDefinitionPayload,
  ReportDefinitionSummary,
  ReportId,
  ReportValidationResult,
  ReportVersionDetail,
  ReportVersionId,
  ReportVersionNo,
  ReportVersionStatus
} from '../../../entities/reporting/definitionTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';

export type ReportDraftState = {
  reportId: ReportId;
  draftVersionId: ReportVersionId;
  expectedVersionNo: ReportVersionNo;
  revisionNo: number;
  status: ReportVersionStatus;
  definitionContentDigest: string;
  createdAt: string;
  updatedAt: string;
  publishedAt?: string | null;
  archivedAt?: string | null;
  definition: ReportDefinitionPayload;
  dirty: boolean;
};

type UseReportDraftOptions = {
  publishedReportCode?: string;
};

export function useReportDraft(reportId: ReportId | undefined, options: UseReportDraftOptions = {}) {
  const publishedReportCode = options.publishedReportCode;
  const hasSource = reportId !== undefined || publishedReportCode !== undefined;
  const [draft, setDraft] = useState<ReportDraftState>();
  const [reportDefinition, setReportDefinition] = useState<ReportDefinitionSummary>();
  const [validation, setValidation] = useState<ReportValidationResult | null>();
  const [loading, setLoading] = useState(hasSource);
  const [readAttempt, setReadAttempt] = useState(0);
  const [retryable, setRetryable] = useState(false);
  const [saving, setSaving] = useState(false);
  const [creatingDraft, setCreatingDraft] = useState(false);
  const [error, setError] = useState<string>();
  const sequence = useRef(0);
  const editSequence = useRef(0);
  const draftRef = useRef<ReportDraftState>();
  const pendingSave = useRef<Promise<ReportVersionDetail | undefined>>();
  const creatingRef = useRef(false);
  const storeDraft = useCallback((next: ReportDraftState | undefined) => {
    draftRef.current = next;
    setDraft(next);
  }, []);

  useEffect(() => {
    const current = ++sequence.current;
    editSequence.current = 0;
    setRetryable(false);
    pendingSave.current = undefined;
    setSaving(false);
    setCreatingDraft(false);
    creatingRef.current = false;
    setValidation(undefined);
    if (reportId === undefined && publishedReportCode === undefined) {
      storeDraft(undefined);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(undefined);
    storeDraft(undefined);
    setReportDefinition(undefined);
    void loadCurrentVersion(reportId, publishedReportCode).then(({ version, definition }) => {
      if (sequence.current !== current) return;
      storeDraft(toDraftState(reportId ?? version.reportDefinitionId, version, version.definition, false));
      setValidation(version.validation);
      setReportDefinition(definition);
    }).catch((caught: unknown) => {
      if (sequence.current !== current) return;
      if (caught instanceof ApiError && caught.kind === 'permission') {
        setError('无权查看当前报表设计。');
      } else if (caught instanceof ApiError && caught.status === 404) {
        setError('当前报表或版本不存在，可能已删除。');
      } else {
        setRetryable(caught instanceof ApiError
          ? caught.kind === 'network' || caught.kind === 'server' || caught.status === 408 || caught.status === 429
          : !(caught instanceof Error && caught.message === 'REPORT_DESIGN_VERSION_NOT_FOUND'));
        setError(messageFor(caught, '草稿加载失败'));
      }
    }).finally(() => {
      if (sequence.current === current) setLoading(false);
    });
    return () => { sequence.current += 1; };
  }, [publishedReportCode, reportId, storeDraft, readAttempt]);

  const updateDefinition = useCallback((update: (definition: ReportDefinitionPayload) => ReportDefinitionPayload) => {
    const current = draftRef.current;
    if (current === undefined || current.status !== 'DRAFT') return;
    editSequence.current += 1;
    storeDraft({
      ...current,
      definition: update(current.definition),
      dirty: true
    });
    setValidation(undefined);
  }, [storeDraft]);

  const save = useCallback((): Promise<ReportVersionDetail | undefined> => {
    if (pendingSave.current !== undefined) return pendingSave.current;
    const draft = draftRef.current;
    if (draft === undefined || draft.status !== 'DRAFT') return Promise.resolve(undefined);
    const currentGeneration = sequence.current;
    const savedEditSequence = editSequence.current;
    setSaving(true);
    setError(undefined);
    const operation = (async () => { try {
      const version = await reportingApi.saveDraft(draft.reportId, {
        draftVersionId: draft.draftVersionId,
        expectedVersionNo: draft.expectedVersionNo,
        definition: draft.definition
      });
      if (sequence.current !== currentGeneration) return undefined;
      const hasNewerEdits = editSequence.current !== savedEditSequence;
      const current = draftRef.current;
      if (current === undefined || current.reportId !== draft.reportId || current.draftVersionId !== draft.draftVersionId) return undefined;
      storeDraft(toDraftState(
          draft.reportId,
          version,
          hasNewerEdits ? current.definition : version.definition,
          hasNewerEdits
        ));
      if (!hasNewerEdits) {
        setValidation(version.validation);
      }
      return version;
    } catch (caught) {
      if (sequence.current === currentGeneration) setError(messageFor(caught, '草稿保存失败'));
      return undefined;
    } finally {
      if (sequence.current === currentGeneration) { setSaving(false); pendingSave.current = undefined; }
    }
    })();
    pendingSave.current = operation;
    return operation;
  }, [storeDraft]);

  const saveLatest = useCallback(async () => {
    const generation = sequence.current;
    while (draftRef.current?.dirty || pendingSave.current !== undefined) {
      if (await save() === undefined || sequence.current !== generation) return undefined;
    }
    return draftRef.current;
  }, [save]);

  const applyServerVersion = useCallback((version: ReportVersionDetail) => {
    const current = draftRef.current;
    if (current === undefined || current.reportId !== version.reportDefinitionId || (current.dirty && current.draftVersionId !== version.id)) return;
    storeDraft(toDraftState(current.reportId, version, current.dirty ? current.definition : version.definition, current.dirty));
    setValidation(current.dirty ? undefined : version.validation);
  }, [storeDraft]);

  const createDraftFromCurrentVersion = useCallback(async () => {
    const draft = draftRef.current;
    if (draft === undefined || draft.status === 'DRAFT' || creatingRef.current || pendingSave.current !== undefined) return undefined;
    const currentGeneration = sequence.current;
    creatingRef.current = true;
    setCreatingDraft(true);
    setError(undefined);
    try {
      const definition = reportDefinition ?? await reportingApi.getReport(draft.reportId);
      if (sequence.current !== currentGeneration) return undefined;
      if (definition.currentDraftVersionId !== undefined && definition.currentDraftVersionId !== null) {
        setReportDefinition(definition);
        setError('当前报表已有编辑草稿，请从设计入口继续编辑。');
        return undefined;
      }
      const created = await reportingApi.createDraft(draft.reportId, {
        expectedDefinitionVersionNo: definition.versionNo,
        sourceVersionId: draft.draftVersionId
      });
      if (sequence.current !== currentGeneration) return undefined;
      editSequence.current = 0;
      storeDraft(toDraftState(draft.reportId, created, created.definition, false));
      setValidation(created.validation);
      setReportDefinition({
        ...definition,
        currentDraftVersionId: created.id
      });
      return created;
    } catch (caught) {
      if (sequence.current === currentGeneration) setError(messageFor(caught, '新增版本失败'));
      return undefined;
    } finally {
      if (sequence.current === currentGeneration) { creatingRef.current = false; setCreatingDraft(false); }
    }
  }, [reportDefinition, storeDraft]);

  const canCreateDraftFromCurrentVersion = draft !== undefined
    && draft.status !== 'DRAFT'
    && (reportDefinition?.currentDraftVersionId === undefined || reportDefinition.currentDraftVersionId === null);

  return {
    draft,
    validation,
    reportDefinition,
    setValidation,
    loading,
    saving,
    creatingDraft,
    canCreateDraftFromCurrentVersion,
    error,
    clearError: () => setError(undefined),
    retryRead: retryable && !draft && !loading ? () => setReadAttempt(value => value + 1) : undefined,
    updateDefinition,
    applyServerVersion,
    save,
    saveLatest,
    getCurrentDraft: () => draftRef.current,
    createDraftFromCurrentVersion
  };
}

async function loadCurrentVersion(
  reportId: ReportId | undefined,
  publishedReportCode: string | undefined
): Promise<{ version: ReportVersionDetail; definition?: ReportDefinitionSummary }> {
  if (publishedReportCode !== undefined) {
    const version = await reportingApi.getPublishedByCode(publishedReportCode);
    const definition = await reportingApi.getReport(version.reportDefinitionId).catch(() => undefined);
    return { version, definition };
  }
  if (reportId === undefined) {
    throw new Error('REPORT_DESIGN_VERSION_NOT_FOUND');
  }
  try {
    return { version: await reportingApi.getDraft(reportId) };
  } catch (caught) {
    if (!isReportNotFound(caught)) {
      throw caught;
    }
    const definition = await reportingApi.getReport(reportId);
    if (definition.currentPublishedVersionId === undefined || definition.currentPublishedVersionId === null) {
      throw new Error('REPORT_DESIGN_VERSION_NOT_FOUND');
    }
    return {
      version: await reportingApi.getVersion(reportId, definition.currentPublishedVersionId),
      definition
    };
  }
}

function toDraftState(
  reportId: ReportId,
  version: ReportVersionDetail,
  definition: ReportDefinitionPayload,
  dirty: boolean
): ReportDraftState {
  return {
    reportId,
    draftVersionId: version.id,
    expectedVersionNo: version.versionNo,
    revisionNo: version.revisionNo,
    status: version.status,
    definitionContentDigest: version.definitionContentDigest,
    createdAt: version.createdAt,
    updatedAt: version.updatedAt,
    publishedAt: version.publishedAt,
    archivedAt: version.archivedAt,
    definition,
    dirty
  };
}

function messageFor(caught: unknown, fallback: string): string {
  return caught instanceof Error && caught.message.trim() ? caught.message : fallback;
}

function isReportNotFound(caught: unknown): boolean {
  return caught instanceof Error && (
    caught.message === 'REPORT_NOT_FOUND'
    || ('code' in caught && caught.code === 'REPORT_NOT_FOUND')
  );
}
