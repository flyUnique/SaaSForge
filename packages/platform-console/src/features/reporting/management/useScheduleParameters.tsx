import { Alert, Button, Spin, Typography } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';

import type { ReportVersionDetail } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { JsonObjectEditor, type JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { ReportParameterForm } from '../parameters/ReportParameterForm';
import {
  createReportParameterInputs, parseReportParameters, type ReportParameterDefinition,
  type ReportParameterErrors, type ReportParameterInputs
} from '../parameters/reportParameters';

export type ScheduleParameterLoader = (reportId: string, versionId?: string) => Promise<ReportVersionDetail | undefined>;

type Parameters = Record<string, ReportScalar>;
type Options = {
  reportId?: string;
  versionId?: string;
  initial?: Parameters;
  load?: ScheduleParameterLoader;
  disabled: boolean;
  onEdit: () => void;
};
type Schema = {
  key: string;
  definitions?: ReportParameterDefinition[];
  revision?: number;
  failed?: boolean;
};

const empty: Parameters = {};

export function useScheduleParameters({ reportId, versionId, load, initial = empty, disabled, onEdit }: Options) {
  const key = `${reportId}:${versionId ?? 'current'}`;
  const requests = useRequestEpoch();
  const [response, setResponse] = useState<Schema>();
  const [attempt, setAttempt] = useState(0);
  const [drafts, setDrafts] = useState<Record<string, ReportParameterInputs>>({});
  const [errors, setErrors] = useState<ReportParameterErrors>({});
  const section = useRef<HTMLDivElement>(null);
  const focusError = useRef(false);
  const raw = useRef<JsonObjectEditorHandle>(null);
  const custom = useRef(new Map<string, Record<string, unknown>>());
  const initialManual = useMemo(() => custom.current.get(key) ?? initial, [initial, key]);
  const [editingManual, setEditingManual] = useState(false);
  const schema = response?.key === key ? response : undefined;
  const loading = !!reportId && !!load && !schema;

  useEffect(() => {
    setErrors({});
    setEditingManual(false);
    setResponse(undefined);
    if (!reportId || !load) return;
    const current = requests.begin('parameters');
    void load(reportId, versionId).then(result => {
      if (!current()) return;
      if (result && (result.reportDefinitionId !== reportId || (versionId && result.id !== versionId))) {
        setResponse({ key, failed: true });
        return;
      }
      setResponse({ key, definitions: result?.definition.parameters, revision: result?.revisionNo });
    }).catch(() => { if (current()) setResponse({ key, failed: true }); });
    return () => requests.invalidate('parameters');
  }, [attempt, key, load, reportId, requests, versionId]);

  useEffect(() => {
    if (focusError.current && !disabled && Object.keys(errors).length) {
      focusError.current = false;
      section.current?.querySelector<HTMLElement>('input[aria-invalid="true"]')?.focus();
    }
  }, [errors, disabled]);

  const definitions = schema?.definitions;
  const mismatch = definitions && Object.entries(initial).some(([name, value]) =>
    !definitions.some(field => field.parameterKey === name && (value?.type === field.valueType || value?.type === 'NULL')));
  const original = createReportParameterInputs(definitions ?? [], initial);
  const values = drafts[key] ?? original;

  function validate(): Parameters | undefined {
    if (loading) return;
    if (raw.current) return raw.current.validate() as Parameters;
    if (!definitions || mismatch) return;
    const result = parseReportParameters(definitions, values);
    setErrors(result.errors);
    if (!result.successful) { focusError.current = true; return; }

    // Keep inherited defaults implicit. Following a route must not pin today's default values.
    const overrides = { ...initial };
    for (const { parameterKey: name } of definitions) {
      if (values[name] === original[name]) continue;
      if (Object.prototype.hasOwnProperty.call(result.parameters, name)) overrides[name] = result.parameters[name];
      else delete overrides[name];
    }
    return overrides;
  }

  const fields = !reportId ? <Typography.Text type="secondary">选择报表后可配置运行参数。</Typography.Text>
    : loading ? <span role="status"><Spin size="small" /> 正在读取参数…</span>
      : definitions && !mismatch && initialManual === initial
        ? definitions.length ? <div className="report-schedule-parameters" ref={section}>
            <Typography.Text type="secondary">按版本 {schema.revision} 填写，未修改的默认值跟随执行版本。</Typography.Text>
            <ReportParameterForm disabled={disabled} definitions={definitions} values={values} errors={errors}
              onChange={next => {
                onEdit();
                setErrors(previous => Object.fromEntries(Object.entries(previous).filter(([name]) => values[name] === next[name])));
                setDrafts(previous => ({ ...previous, [key]: next }));
              }} />
          </div> : <Typography.Text type="secondary">此版本无需运行参数。</Typography.Text>
        : <>
          {schema?.failed && <Alert showIcon type="warning" message="未能读取参数定义，可手动配置。"
            action={<Button size="small" disabled={disabled || editingManual} onClick={() => setAttempt(value => value + 1)}>重试</Button>} />}
          {mismatch && <Alert showIcon type="warning" message="原有参数与所选版本不完全匹配，请核对后再保存。" />}
          <JsonObjectEditor key={key} ref={raw} disabled={disabled} value={initialManual}
            onEdit={() => { setEditingManual(true); onEdit(); }} onDraftChange={next => { if (next) custom.current.set(key, next); }}
            addButtonLabel="新增参数" emptyText="暂无参数" ariaLabelPrefix="调度参数" />
        </>;

  return { fields, loading, validate };
}
