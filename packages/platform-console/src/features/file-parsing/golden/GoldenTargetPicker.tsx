import { Alert, Button, Card, List, Select, Space, Typography } from 'antd';
import { useCallback, useId, useLayoutEffect, useRef, useState } from 'react';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import type { FileParseDebugMode, FileParseDebugSide, FileParseDebugTargetSelection, FileParseDebugTemplate } from '../../../entities/file-parsing/debugTypes';
import type { FileParseProfileVersion } from '../../../entities/file-parsing/types';
import { getFileParseProfile, listFileParseProfiles } from '../../../shared/api/fileParsingApi';
import { getAiUseCase, listAiUseCases } from '../../../shared/api/aiUseCaseApi';
import { listMetadataVersions } from '../../../shared/api/metadataChangeApi';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { QueryFeedback } from './GoldenFeedback';
import { useGoldenQuery } from './useGoldenQuery';

type Props = { side: FileParseDebugSide; mode: FileParseDebugMode; onChange: (target: FileParseDebugTargetSelection | null) => void; disabled?: boolean; onForbidden?: () => void };
export function GoldenTargetPicker(props: Props) {
  const { side, onChange, disabled, onForbidden } = props;
  const label = side === 'CANDIDATE' ? '候选' : '基线';
  const profiles = useGoldenQuery('target-profiles', listFileParseProfiles, onForbidden);
  const [profile, setProfile] = useState<string>();
  const [epoch, setEpoch] = useState(0);
  return <Card className="golden-run-target" size="small" title={`${label}精确目标`}>
    <QueryFeedback query={profiles} />
    <Space wrap>{profiles.data?.map(item => <Button key={item.profileId} disabled={disabled} onClick={() => { onChange(null); setProfile(item.profileCode); setEpoch(value => value + 1); }}>{label} Profile {item.displayName} ({item.profileCode})</Button>)}</Space>
    {profile && <TargetVersion key={`${profile}:${epoch}`} {...props} profile={profile} label={label} />}
    <Button disabled={disabled} onClick={() => { onChange(null); setEpoch(value => value + 1); profiles.reload(); }}>刷新{label}版本</Button>
  </Card>;
}
function TargetVersion({ profile, label, ...props }: Props & { profile: string; label: string }) {
  const { mode, side, onChange, onForbidden, disabled } = props;
  const load = useCallback((signal: AbortSignal) => getFileParseProfile(profile, signal), [profile]);
  const query = useGoldenQuery(profile, load, onForbidden);
  const [chosen, setChosen] = useState<FileParseProfileVersion>();
  const [templates, setTemplates] = useState<FileParseDebugTemplate[]>([]);
  const [chooseTemplates, setChooseTemplates] = useState<boolean>();
  const panelId = useId();
  const publish = useCallback((version: FileParseProfileVersion, selections: FileParseDebugTemplate[]) => onChange({ side, kind: version.status === 'DRAFT' ? 'DRAFT_SNAPSHOT' : 'PUBLISHED', versionId: version.profileVersionId, rowVersion: version.rowVersionNo, contentHash: version.contentHash, templates: mode === 'RULE_REPLAY' ? [] : selections }), [onChange, side, mode]);
  const setChoices = useCallback((next: FileParseDebugTemplate[]) => { setTemplates(next); if (chosen) publish(chosen, next); }, [chosen, publish]);
  return <Space direction="vertical" style={{ width: '100%' }}>
    <QueryFeedback query={query} />
    <Space wrap>{query.data?.versions.filter(version => version.status !== 'RETIRED').map(version => <Button key={version.profileVersionId} disabled={disabled} onClick={() => { setChosen(version); setTemplates([]); publish(version, []); }}>{label} {version.status} {version.versionNo} · ID {version.profileVersionId}</Button>)}</Space>
    {chosen && <><Typography.Text>已选 {chosen.status} / {chosen.profileVersionId} / CAS {chosen.rowVersionNo} / SHA256 {chosen.contentHash}</Typography.Text>
      {mode === 'PARSE_COMPARE' && <><Alert type="info" message="未指定的 AI 依赖由服务端冻结当前有效原生模板与模型关联。只有选择自定义模板时才读取 AI 目录。" />
        <Button disabled={disabled} aria-expanded={!!chooseTemplates} aria-controls={panelId}
          onClick={() => setChooseTemplates(open => !open)}>
          {chooseTemplates ? '收起原生 AI 模板' :
            templates.length ? `选择原生 AI 模板（已选 ${templates.length}）` : '选择原生 AI 模板（可选）'}
        </Button>
        <div id={panelId} hidden={!chooseTemplates}>
          {chooseTemplates !== undefined && <GoldenTemplates key={chosen.profileVersionId}
            value={templates} onChange={setChoices} disabled={disabled} onForbidden={onForbidden} />}
        </div>
      </>}</>}
  </Space>;
}
function GoldenTemplates({ value, onChange, disabled, onForbidden }: { value: FileParseDebugTemplate[]; onChange: (value: FileParseDebugTemplate[]) => void; disabled?: boolean; onForbidden?: () => void }) {
  const list = useGoldenQuery('native-use-cases', listAiUseCases, onForbidden);
  const [code, setCode] = useState<string>();
  const inputId = useId();
  const returnTo = useRef<string>();
  useLayoutEffect(() => {
    const id = returnTo.current;
    returnTo.current = undefined;
    if (id) restoreOverlayFocus(() => document.getElementById(id));
  }, [value]);
  function remove(index: number) {
    const remaining = value.filter((_, i) => i !== index);
    returnTo.current = remaining.length ? `${inputId}-remove-${Math.min(index, remaining.length - 1)}` : inputId;
    onChange(remaining);
  }
  return <Space direction="vertical" style={{ width: '100%' }}>
    <Alert type="info" message="解析对比可能调用 OCR/AI。可为目标依赖的用例指定原生已发布模板；未指定的依赖由服务端冻结当前有效模板。模型沿用服务端用例关联。" />
    <QueryFeedback query={list} />
    <Select aria-label="原生 AI 用例" id={inputId} style={{ width: '100%' }} disabled={disabled} value={code} onChange={setCode} options={list.data?.map(item => ({ value: item.useCaseCode, label: `${item.useCaseCode} · ${item.modelProfileCode}`, disabled: !item.enabled || item.executionMode !== 'SYNC' }))} />
    <List dataSource={value} renderItem={(item, index) => <List.Item key={item.useCaseCode}>
      <Space wrap>
        <span className="golden-break-word">{item.useCaseCode} / {item.metadataScope} / 原生模板 ID {item.templateId}</span>
        <Button id={`${inputId}-remove-${index}`} disabled={disabled} aria-label={`移除模板 ${item.useCaseCode}`}
          onClick={() => remove(index)}>移除模板</Button>
      </Space>
    </List.Item>} />
    {code && <NativeTemplates key={code} code={code} disabled={disabled} onForbidden={onForbidden} onSelect={template => onChange([...value.filter(item => item.useCaseCode !== code), template])} />}
  </Space>;
}
function NativeTemplates({ code, onSelect, disabled, onForbidden }: { code: string; onSelect: (template: FileParseDebugTemplate) => void; disabled?: boolean; onForbidden?: () => void }) {
  const [scope, setScope] = useState<'APP' | 'TENANT'>('APP');
  const [pageNo, setPageNo] = useState(1);
  const loadDetail = useCallback((signal: AbortSignal) => getAiUseCase(code, signal), [code]);
  const detail = useGoldenQuery(code, loadDetail, onForbidden);
  const loadVersions = useCallback((signal: AbortSignal) => listMetadataVersions({ scope, resourceType: 'AI_PROMPT', resourceKey: code }, { pageNo, pageSize: 20 }, signal), [code, scope, pageNo]);
  const versions = useGoldenQuery(`${code}:${scope}:${pageNo}`, loadVersions, onForbidden);
  const { pager } = usePageStepFocus(versions.loading);
  const effective = detail.data?.tenantUseCase ?? detail.data?.sharedUseCase;
  return <>
    <QueryFeedback query={detail} /><QueryFeedback query={versions} />
    <Typography.Text>当前有效模型关联：{effective?.modelProfileCode ?? '不可用'}</Typography.Text>
    <Select aria-label="模板归属" value={scope} disabled={disabled} onChange={next => { setScope(next); setPageNo(1); }} options={[{ value: 'APP', label: 'APP 原生模板' }, { value: 'TENANT', label: 'TENANT 原生模板' }]} />
    <List dataSource={versions.data?.items ?? []} renderItem={item => <List.Item key={item.id}><Button disabled={disabled || !effective?.enabled || !['ACTIVE', 'RETIRED'].includes(item.lifecycle ?? '')} onClick={() => onSelect({ useCaseCode: code, templateId: item.id, metadataScope: scope })}>使用 {scope} 模板 {item.id} · 版本 {item.versionNo} · {item.lifecycle}</Button></List.Item>} />
    <Space {...pager} wrap><Button disabled={disabled || pageNo === 1 || versions.loading} onClick={() => setPageNo(pageNo - 1)}>上一页模板</Button><Button disabled={disabled || !versions.data?.hasNext || versions.loading} onClick={() => setPageNo(pageNo + 1)}>下一页模板</Button></Space>
  </>;
}
