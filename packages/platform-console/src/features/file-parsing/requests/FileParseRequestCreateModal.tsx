import { IntegerFormItem } from '../../../shared/design/IntegerFormItem';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import { downloadBlob } from '../../../shared/utils/downloadBlob';
import { Alert, Button, Collapse, Descriptions, Form, Input, List, Modal, Select, Space, Typography } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { FileParseProfileSummary } from '../../../entities/file-parsing/types';
import { ensureFileParseDemoProfile, getFileParseDemoReferenceFile, listFileParseProfiles } from '../../../shared/api/fileParsingApi';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { useAuth } from '../../auth/AuthProvider';
import { usePermissionRequirement } from '../../permissions/usePermission';
import { useFileParseRequestSubmission } from './useFileParseRequestSubmission';
import type { FileParseRequestCreated, FileParseRequestForm } from './useFileParseRequestSubmission';
export type { FileParseRequestCreated } from './useFileParseRequestSubmission';

const demoCode = 'demo-batch-document';
export const FILE_PARSE_REQUEST_ACCEPT = 'application/pdf,image/jpeg,image/png,image/webp,application/zip,application/x-zip-compressed,text/plain,application/json,text/csv,.zip,.pdf,.png,.jpg,.jpeg,.webp,.txt,.json,.csv';
type Props = { open: boolean; initialProfileCode?: string; onClose: () => void; onSubmitted: (result: FileParseRequestCreated) => void | Promise<void>; onViewRequest?: (result: FileParseRequestCreated) => void };
export function FileParseRequestCreateModal(props: Props) {
  const auth = useAuth();
  const canSubmit = usePermissionRequirement({ permissions: ['file-parsing:request:debug'] });
  const canReadProfile = usePermissionRequirement({ permissions: ['file-parsing:profile:read'] });
  const owner = JSON.stringify([auth.sessionVersion, auth.me?.app, auth.me?.tenant, auth.me?.principal, [...auth.permissionsSet].sort(), [...auth.rolesSet].sort()]);
  if (!props.open || !canSubmit || !auth.isAuthenticated || auth.isInitializing || auth.isSwitchingTenant) return null;
  return <RequestCreateSession key={owner} {...props} canReadProfile={canReadProfile} />;
}
function RequestCreateSession({ initialProfileCode, onClose, onSubmitted, onViewRequest, canReadProfile }: Props & { canReadProfile: boolean }) {
  useOverlayFocusRestore();
  const [form] = Form.useForm<FileParseRequestForm>();
  const [profiles, setProfiles] = useState<FileParseProfileSummary[]>([]);
  const [loading, setLoading] = useState(canReadProfile);
  const [catalogError, setCatalogError] = useState<string>();
  const [referencePending, setReferencePending] = useState(false);
  const [referenceError, setReferenceError] = useState<string>();
  const [defaults] = useState(() => ({ bizType: '', bizId: `parse-batch-${Date.now()}`, bizRole: '', priority: 5, idempotencyKey: crypto.randomUUID() }));
  const cancelButton = useRef<HTMLButtonElement>(null);
  const viewButton = useRef<HTMLButtonElement>(null);
  const submitTrigger = useRef<HTMLElement>();
  const submissionError = useRef<HTMLDivElement>(null);
  const requests = useRequestEpoch();
  const demoLock = useSubmissionLock();
  const submission = useFileParseRequestSubmission(form, onSubmitted);
  const editor = useEditorInteraction({ open: true, busy: demoLock.pending, onClose });
  const { dirty, markDirty, pending: busy } = editor;
  const error = submission.error ?? editor.error;
  useLayoutEffect(() => {
    if (busy || !submitTrigger.current) return;
    if (submission.result) focusDrawerResult(viewButton.current ?? cancelButton.current, submitTrigger.current);
    else if (error) focusDrawerResult(submissionError.current, submitTrigger.current);
    submitTrigger.current = undefined;
  }, [busy, submission.result, error]);
  const guard = useDraftNavigationGuard((dirty && !submission.result) || busy, undefined, { pending: busy });
  const canReadRequest = usePermissionRequirement({ permissions: ['file-parsing:request:read'] });
  async function loadProfiles() {
    if (!canReadProfile) return;
    const current = requests.begin('profiles'); setLoading(true); setCatalogError(undefined);
    try {
      const all = await listFileParseProfiles(); if (!current()) return;
      const next = all.filter(profile => profile.status === 'ACTIVE' && profile.currentVersionId);
      setProfiles(next);
      if (!form.getFieldValue('profileCode')) {
        const selected = initialProfileCode ? next.find(profile => profile.profileCode === initialProfileCode)?.profileCode : next[0]?.profileCode;
        form.setFieldValue('profileCode', selected);
      }
    } catch (error) { if (current()) setCatalogError(error instanceof Error ? error.message : '配置加载失败'); }
    finally { if (current()) setLoading(false); }
  }
  useEffect(() => { void loadProfiles(); return () => requests.invalidate('profiles'); }, [canReadProfile]); // eslint-disable-line react-hooks/exhaustive-deps
  const markAcceptedClean = editor.markClean;
  useEffect(() => { if (submission.result) markAcceptedClean(); }, [submission.result, markAcceptedClean]);
  async function initializeDemo() {
    if (editor.isLocked() || submission.frozen || submission.result) return;
    await demoLock.run(async () => {
      const current = requests.begin('demo'); setCatalogError(undefined);
      try {
        const demo = await ensureFileParseDemoProfile(); if (!current()) return;
        const next = await listFileParseProfiles(); if (!current()) return;
        setProfiles(next.filter(profile => profile.status === 'ACTIVE' && profile.currentVersionId));
        form.setFieldsValue({ profileCode: demo.profileCode, bizType: 'FILE_PARSE_DEMO_BATCH', bizRole: 'DEMO_INPUT' }); markDirty();
      } catch (error) { if (current()) setCatalogError(error instanceof Error ? error.message : '示例初始化失败'); }
    });
  }
  async function downloadReference() {
    if (editor.isLocked() || submission.frozen || submission.result || demoLock.isLocked() || referencePending) return;
    const current = requests.begin('reference'); setReferencePending(true); setReferenceError(undefined);
    try {
      const response = await getFileParseDemoReferenceFile(); if (!current()) return;
      downloadBlob(response.blob, response.filename ?? 'file-parsing-flow-reference.zip');
    } catch (error) { if (current()) setReferenceError(error instanceof Error ? error.message : '参考文件下载失败'); }
    finally { if (current()) setReferencePending(false); }
  }
  const disabled = busy || submission.frozen || Boolean(submission.result);
  return <>
    {guard.hasRouter && <DraftRouteGuard blocked={(dirty && !submission.result) || busy} pending={busy} />}
    <Modal title="新建解析" open width="min(760px, calc(100vw - 24px))" onCancel={() => void (submission.result ? onClose() : editor.close())}
      closable={!busy} keyboard={!busy} maskClosable={false} footer={<Space wrap>
        <Button ref={cancelButton} aria-label={submission.result ? '关闭新建解析' : '取消新建解析'} disabled={busy} onClick={() => void (submission.result ? onClose() : editor.close())}>{submission.result ? '关闭' : '取消'}</Button>
        {submission.result ? canReadRequest && onViewRequest && <Button key="view" ref={viewButton} type="primary" disabled={busy} onClick={() => onViewRequest(submission.result!)}>查看解析任务</Button>
          : <Button key="submit" type="primary" loading={busy && !demoLock.pending} disabled={!canReadProfile || demoLock.pending || loading}
            onClick={event => {
              if (demoLock.isLocked() || editor.isLocked()) return;
              submitTrigger.current = event.currentTarget;
              void editor.submit(submission.submit, form);
            }}>{submission.frozen ? '重试同一解析请求' : '上传并提交解析'}</Button>}
      </Space>}>
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert type="info" showIcon message="使用已发布配置创建正式解析任务" description="文件将真实上传，并按业务引用绑定；解析结果在任务中查看和审核。" />
        {!canReadProfile && <Alert type="warning" message="需要配置读取权限才能选择已发布配置。" />}
        {catalogError && <Alert type="error" showIcon message={catalogError} action={<Button disabled={busy || submission.frozen} onClick={() => void loadProfiles()}>重试配置读取</Button>} />}
        {error && <div ref={submissionError} tabIndex={-1}><Alert type="error" showIcon message={error} /></div>}
        {submission.frozen && !submission.result && <Alert type="warning" showIcon message="原解析请求已冻结" description="响应异常不代表未受理。重试将使用同一幂等键和同一文件引用；如需改为新的请求，请关闭后显式新建。" />}
        <Form name="fileParseRequestCreate" form={form} layout="vertical" disabled={disabled || !canReadProfile} scrollToFirstError={{ focus: true }} onValuesChange={changed => {
            if ('files' in changed) submission.clearUploads();
            markDirty();
          }}
          initialValues={defaults}>
          <Form.Item name="profileCode" label="解析配置" rules={[{ required: true, message: '请选择已发布的解析配置' }]}>
            <Select loading={loading} placeholder="选择已发布配置" showSearch optionFilterProp="label" options={profiles.map(profile => ({ value: profile.profileCode, label: `${profile.displayName}（${profile.profileCode}）` }))}
              onChange={code => { if (code === demoCode) form.setFieldsValue({ bizType: 'FILE_PARSE_DEMO_BATCH', bizRole: 'DEMO_INPUT' }); else form.setFieldsValue({ bizType: '', bizRole: '' }); }} />
          </Form.Item>
          <Form.Item name="bizType" label="业务类型" rules={[{ required: true, whitespace: true }]}><Input /></Form.Item>
          <Form.Item name="bizId" label="业务 ID" rules={[{ required: true, whitespace: true }]}><Input /></Form.Item>
          <Form.Item name="bizRole" label="文件角色前缀" rules={[{ required: true, whitespace: true }]}><Input /></Form.Item>
          <IntegerFormItem name="priority" label="优先级" min={0} max={100} />
          <Form.Item name="idempotencyKey" label="幂等键" rules={[{ required: true, whitespace: true }]}><Input /></Form.Item>
          {!submission.result && (
            <Form.Item name="files" style={{ marginBottom: 0 }}
              rules={[{ required: true, type: 'array', min: 1, message: '请至少选择一个本地文件' }]}>
              <RequestFiles disabled={disabled || !canReadProfile} />
            </Form.Item>
          )}
        </Form>
        {!!submission.uploadedFiles.length && <Descriptions title="已上传文件" column={1} items={submission.uploadedFiles.map(file => ({ key: file.fileCode, label: file.originalFilename, children: file.fileCode }))} />}
        {submission.result && <><Alert type="success" showIcon message="解析请求已受理" />{submission.resultNotice && <Alert type="warning" message={submission.resultNotice} />}
          <Descriptions column={1} items={[{ key: 'request', label: '请求编号', children: submission.result.requestId }, { key: 'version', label: '实际配置版本', children: submission.result.profileVersionId }, { key: 'status', label: '状态', children: submission.result.status }]} />
          {!canReadRequest && <Alert type="info" message="当前权限允许创建解析；任务详情需要请求读取权限。" />}</>}
        {!submission.result && canReadProfile && <Collapse items={[{ key: 'demo', label: '接入示例（可选）', children: <Space direction="vertical" style={{ width: '100%' }}>
          <Typography.Text strong>原生 Flow 参考</Typography.Text>
          <Typography.Paragraph>按页并行、条件判断和短文本质量备用，不调用外部 OCR/AI。上传参考 ZIP 后确认两页属于同一分组；完成解析后在 Golden 样本版本中预览并应用内置期望。</Typography.Paragraph>
          <Space wrap><Button disabled={disabled || loading || referencePending} loading={demoLock.pending} onClick={() => void initializeDemo()}>初始化内置示例 Profile</Button>
            <Button disabled={disabled || loading || referencePending} loading={referencePending} onClick={() => void downloadReference()}>下载两页参考 ZIP</Button></Space>
          {referenceError && <Alert type="error" showIcon message={referenceError} />}
          <Typography.Text type="secondary">下载不创建解析任务；初始化发布参考配置，上传仍需显式提交。示例 Handler 不代表真实业务匹配与入库。</Typography.Text>
        </Space> }]} />}
      </Space>
    </Modal>
  </>;
}

function RequestFiles({ value = [], onChange, disabled, ...field }: {
  id?: string;
  value?: File[];
  onChange?: (files: File[]) => void;
  disabled: boolean;
}) {
  const input = useRef<HTMLInputElement>(null);
  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <div>
        <Button {...field} disabled={disabled} onClick={() => input.current?.click()}>选择本地文件</Button>
        {/* Ant Form sets file inputs to display: block even when they have the hidden attribute. */}
        <input ref={input} type="file" hidden style={{ display: 'none' }} tabIndex={-1} multiple accept={FILE_PARSE_REQUEST_ACCEPT}
          aria-label="选择本地文件" disabled={disabled} onChange={event => {
            const chosen = Array.from(event.target.files ?? []);
            event.target.value = '';
            if (chosen.length) onChange?.(chosen);
          }} />
      </div>
      {value.length
        ? <List size="small" bordered dataSource={value} renderItem={file => <List.Item>{file.name} · {file.size} bytes</List.Item>} />
        : <Typography.Text type="secondary">支持 PDF、图片、ZIP 及原生文本/JSON/CSV；具体格式以所选配置约束为准，可一次选择多个文件。</Typography.Text>}
    </Space>
  );
}
