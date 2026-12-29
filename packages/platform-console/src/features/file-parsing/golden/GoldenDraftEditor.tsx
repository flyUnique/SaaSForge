import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { Alert, Button, Space, Spin, Typography } from 'antd';
import { forwardRef, useCallback, useEffect, useImperativeHandle, useRef, useState } from 'react';
import type { FileParseDebugTargetSelection, FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
import type { FileParseProfileDetail, FileParseProfileVersion, FileParseProfileValidationResult } from '../../../entities/file-parsing/types';
import { createFileParseProfileDraft, getFileParseCapabilityCatalog, getFileParseProfile, saveFileParseProfileDraft, validateFileParseProfileDraft } from '../../../shared/api/fileParsingApi';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { FileParseProfileDefinitionEditor } from '../profile-editor/FileParseProfileDefinitionEditor';
import type { FileParseProfileDefinitionEditorHandle } from '../profile-editor/FileParseProfileDefinitionEditor';
import { definitionFormValueFromVersion } from '../profile-editor/fileParseProfileEditorOptions';
import type { FileParseProfileDefinitionFormValue } from '../profile-editor/fileParseProfileEditorOptions';
import { MutationFeedback, QueryFeedback } from './GoldenFeedback';
import { SimpleLayoutRuleEditor } from './SimpleLayoutRuleEditor';
import type { SimpleLayoutRuleEditorHandle } from './SimpleLayoutRuleEditor';
import { diagnosticIdentity } from './goldenResultModel';
import { findSimpleLayoutRule, patchSimpleLayoutRule } from './goldenRuleModel';
import { useGoldenMutation } from './useGoldenMutation';
import { useGoldenQuery } from './useGoldenQuery';

export type GoldenDraftRequest = { profileCode: string; entry?: FileParseDiagnosticEntry };
export type GoldenDraftEditorHandle = { mayLeave: () => Promise<boolean> };
type Props = { guardNavigation?: boolean; request?: GoldenDraftRequest; open: boolean; canWriteProfile: boolean; onClose: () => void; onSaved: (target: FileParseDebugTargetSelection, profileCode: string) => void; onForbidden?: () => void; onPendingChange?: (pending: boolean) => void; onDirtyChange?: (dirty: boolean) => void };
export const GoldenDraftEditor = forwardRef<GoldenDraftEditorHandle, Props>(function GoldenDraftEditor(props, ref) {
  if (!props.request || !props.canWriteProfile) return null;
  return <DraftSession key={props.request.profileCode} {...props} request={props.request} ref={ref} />;
});
const DraftSession = forwardRef<GoldenDraftEditorHandle, Props & { request: GoldenDraftRequest }>(function DraftSession({ request, open, guardNavigation = true, onClose, onSaved, onForbidden, onPendingChange, onDirtyChange }, ref) {
  const load = useCallback((signal: AbortSignal) => getFileParseProfile(request.profileCode, signal), [request.profileCode]);
  const query = useGoldenQuery(`edit-draft:${request.profileCode}`, load, onForbidden);
  const mutation = useGoldenMutation(onForbidden);
  const [snapshot, setSnapshot] = useState<FileParseProfileDetail>();
  const [definition, setDefinition] = useState<FileParseProfileDefinitionFormValue>();
  const [dirty, setDirty] = useState(false);
  const [full, setFull] = useState(false);
  const [editorEpoch, setEditorEpoch] = useState(0);
  const { message } = useFeedback();
  const [validation, setValidation] = useState<FileParseProfileValidationResult>();
  const applied = useRef<FileParseProfileDetail>();
  const simpleEditor = useRef<SimpleLayoutRuleEditorHandle>(null);
  const fullEditor = useRef<FileParseProfileDefinitionEditorHandle>(null);
  const confirm = useConfirmAction();
  const confirming = useRef(false);
  const guard = useDraftNavigationGuard(guardNavigation && (dirty || mutation.pending), undefined, { pending: guardNavigation && mutation.pending });
  const apply = useCallback((detail: FileParseProfileDetail) => {
    if (detail.profileCode !== request.profileCode) throw new Error('返回配置与当前编辑对象不一致');
    setSnapshot(detail); setDefinition(definitionFormValueFromVersion(detail.draftVersion ?? detail.currentVersion)); setDirty(false); setFull(false); setEditorEpoch(value => value + 1); setValidation(undefined);
  }, [request.profileCode]);
  useEffect(() => {
    if (query.data && query.data !== applied.current && !dirty) {
      applied.current = query.data;
      if (query.data.profileCode === request.profileCode) apply(query.data);
    }
  }, [query.data, dirty, apply, request.profileCode]);
  useEffect(() => { onPendingChange?.(mutation.pending); }, [mutation.pending, onPendingChange]);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const mayLeave = useCallback(async () => {
    if (mutation.pending || confirming.current) return false;
    if (!dirty) return true;
    confirming.current = true;
    try { return await confirm({ title: '放弃未保存的配置修改？', content: '当前规则草稿尚未保存。', okText: '放弃修改', cancelText: '继续编辑' }); }
    finally { confirming.current = false; }
  }, [dirty, mutation.pending, confirm]);
  useImperativeHandle(ref, () => ({ mayLeave }), [mayLeave]);
  const version = snapshot?.draftVersion;
  const loadBinding = useCallback(async () => version && request.entry ? findSimpleLayoutRule(version, request.entry) : null, [version, request.entry]);
  const binding = useGoldenQuery(version && request.entry ? `edit-rule:${version.profileVersionId}:${version.rowVersionNo}:${diagnosticIdentity(request.entry)}` : null, loadBinding);
  const simple = !full && Boolean(binding.data);
  const loadCatalog = useCallback(() => getFileParseCapabilityCatalog(), []);
  const catalog = useGoldenQuery(snapshot && !simple && !binding.loading ? `draft-catalog:${request.profileCode}` : null, loadCatalog, onForbidden);
  const markDirty = () => { setDirty(true); setValidation(undefined); };
  const collect = async () => {
    if (!version || !definition) throw new Error('当前没有可编辑的草稿');
    if (simple && binding.data && simpleEditor.current) return patchSimpleLayoutRule({ ...version, ...definition }, binding.data, await simpleEditor.current.validate());
    if (!fullEditor.current || !catalog.data) throw new Error('完整配置编辑器或能力目录尚未准备完成');
    return fullEditor.current.validate();
  };
  function save() {
    if (!version || !snapshot || !definition || !dirty) return;
    const exact = version;
    void mutation.execute(async () => {
      const values = await collect();
      return saveFileParseProfileDraft(request.profileCode, { ...values, businessHandlerCode: exact.businessHandlerCode, expectedVersionNo: exact.rowVersionNo });
    }, next => {
      if (next.profileCode !== request.profileCode || next.profileId !== snapshot.profileId || next.status !== 'DRAFT') throw new Error('返回草稿与当前配置不一致');
      const detail = { ...snapshot, draftVersion: next, versions: [...snapshot.versions.filter(item => item.profileVersionId !== next.profileVersionId), next] };
      apply(detail);
      message.success('已保存草稿，尚未运行');
      onSaved(asTarget(next), request.profileCode);
    });
  }
  function reload() {
    void mayLeave().then(leave => { if (leave) { setDirty(false); query.reload(); } });
  }
  return <>
    {guardNavigation && guard.hasRouter && <DraftRouteGuard blocked={dirty || mutation.pending} pending={mutation.pending} />}
    <Drawer title={<span id="golden-draft-title">编辑候选配置草稿 · {request.profileCode}</span>} aria-labelledby="golden-draft-title" open={open} width="min(820px, calc(100vw - 24px))" forceRender closable={!mutation.pending} maskClosable={false} keyboard={!mutation.pending} onClose={() => { void mayLeave().then(leave => { if (leave) onClose(); }); }} footer={<Space wrap>
      <Button type="primary" loading={mutation.pending} disabled={!version || !dirty || binding.loading || query.loading || Boolean(query.error) || (!simple && !catalog.data)} onClick={save}>保存草稿</Button>
      <Button disabled={!version || dirty || mutation.pending || Boolean(query.error)} onClick={() => { void mutation.execute(() => validateFileParseProfileDraft(request.profileCode), setValidation); }}>校验已保存草稿</Button>
      <Button disabled={mutation.pending} onClick={reload}>重新读取草稿</Button>
      <Button disabled={mutation.pending} onClick={() => { void mayLeave().then(leave => { if (leave) onClose(); }); }}>返回工作区</Button>
    </Space>}>
      <Space direction="vertical" className="golden-full-width" size="middle">
        <Alert type="info" message="编辑的是下一次运行的配置草稿，历史结果与规则证据保持原样。" />
        <QueryFeedback query={query} /><MutationFeedback mutation={mutation} />
        {query.data?.profileCode !== undefined && query.data.profileCode !== request.profileCode && <Alert type="error" message="返回配置与当前编辑对象不一致" />}
        {dirty && <Alert type="warning" message="有未保存的规则修改" />}
        {validation && <Alert type={validation.valid ? 'success' : 'error'} message={validation.valid ? '配置草稿校验通过' : '配置草稿校验未通过'} description={validation.errors.join('；')} />}
        {snapshot && !version && <><Alert type="info" message="当前没有草稿，请显式创建后编辑。" /><Button loading={mutation.pending} disabled={!snapshot.currentVersion || mutation.pending} onClick={() => { void mutation.execute(() => createFileParseProfileDraft(request.profileCode), apply); }}>创建配置草稿</Button></>}
        {version && <Typography.Text type="secondary">草稿 v{version.versionNo} · CAS {version.rowVersionNo}</Typography.Text>}
        <QueryFeedback query={binding} />
        {version && binding.loading && <Space role="status"><Spin />正在核验字段规则</Space>}
        {version && definition && !binding.loading && (simple && binding.data ? <>
          <SimpleLayoutRuleEditor key={`${editorEpoch}:${binding.data.canonical}`} ref={simpleEditor} binding={binding.data} disabled={mutation.pending || query.loading} onEdit={markDirty} />
          <Button disabled={mutation.pending} onClick={() => { void mutation.execute(async () => collect(), values => { setDefinition(values); setFull(true); setEditorEpoch(value => value + 1); }); }}>使用完整配置编辑器</Button>
        </> : <><Alert type="info" message="此规则没有唯一的简明编辑关联，使用完整配置编辑器。" /><QueryFeedback query={catalog} /><FileParseProfileDefinitionEditor key={editorEpoch} ref={fullEditor} value={definition} onChange={next => { markDirty(); setDefinition(next); }} onEdit={markDirty} catalog={catalog.data} disabled={mutation.pending || query.loading || !catalog.data} /></>)}
      </Space>
    </Drawer>
  </>;
});
function asTarget(version: FileParseProfileVersion): FileParseDebugTargetSelection {
  return { side: 'CANDIDATE', kind: 'DRAFT_SNAPSHOT', versionId: version.profileVersionId, rowVersion: version.rowVersionNo, contentHash: version.contentHash, templates: [] };
}
