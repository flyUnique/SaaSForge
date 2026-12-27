import { Alert, Button, Form, Modal, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import type { WorkflowTemplateSummary } from '../../entities/workflow/types';
import { ApiError } from '../../shared/api/httpClient';
import {
  findWorkflowStart, previewWorkflowStart, submitWorkflowStart,
  type WorkflowStartPreview, type WorkflowStartReceipt, type WorkflowStartRequest
} from '../../shared/api/workflowManualStartApi';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { maxStartCodeLength, maxStartVersion, validStartCode, validStartVersion } from '../../shared/utils/workflowStartValidation';
import { WorkflowStartFields, WorkflowStartVersionFields } from './WorkflowStartFields';
import { buildStartInput, incompatibleStartPaths, StartFieldError, type StartValues } from './workflowStartInput';
import { clearStart, pendingStart, rememberStart, type PendingStart } from './workflowStartRecovery';

type Props = {
  template?: WorkflowTemplateSummary;
  storageKey: string;
  appId: string;
  tenantId: string;
  canRead: boolean;
  onAccepted?: () => void;
  onClose: () => void;
};

const effects = {
  AGENT: '运行 Agent', TOOL: '调用工具', HTTP: '发送 HTTP 请求', SANDBOX: '执行沙箱代码',
  SUB_WORKFLOW: '启动子流程', APPROVAL: '发起审批', FORM: '创建表单任务'
};

function StartSummary({ preview, onRevise }: { preview: WorkflowStartPreview; onRevise?: () => void }) {
  return <>
    <Typography.Paragraph>{preview.flowName}（{preview.flowCode}） · v{preview.version} ·
      {preview.metadataScope === 'TENANT' ? '租户版本' : '应用共享版本'}
      {onRevise && <Button type="link" size="small" onClick={onRevise}>修改流程或版本</Button>}
    </Typography.Paragraph>
    <Typography.Paragraph>应用 {preview.appName}（{preview.appId}） · 运行租户 {preview.tenantName ?? preview.tenantCode}（{preview.tenantId}）</Typography.Paragraph>
    <Alert showIcon type="warning" message="将创建真实运行，提交后可能立即执行"
      description={preview.effects.length ? '此流程可能' + preview.effects.map(type => effects[type]).join('、') + '。' : undefined} />
  </>;
}

function errorMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 403 || error.status === 401) return '当前会话已失效或无权启动，请重新确认权限。';
    switch (error.code) {
      case 'WORKFLOW_TEMPLATE_NOT_FOUND': return '当前租户没有此流程的有效发布版本，请检查流程编码。';
      case 'WORKFLOW_TEMPLATE_BINDING_INVALID': return '有效版本已变化，请重新检查版本和参数。';
      case 'WORKFLOW_START_DECLARATION_INVALID': return '此版本的启动参数声明不完整，请联系模板维护人。';
      case 'WORKFLOW_START_INPUT_INVALID': return '启动参数与发布版本不符，请检查填写内容。';
    }
  }
  return '操作未完成，请检查版本和参数后重试。';
}

export function WorkflowStartDialog({ template, storageKey, appId, tenantId, canRead, onAccepted, onClose }: Props) {
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const [code, setCode] = useState(template?.flowCode ?? '');
  const [version, setVersion] = useState(template?.publishedVersion?.toString() ?? '');
  const [review, setReview] = useState<{ preview: WorkflowStartPreview; stale: boolean }>();
  const preview = review?.stale ? undefined : review?.preview;
  const [values, setValues] = useState<StartValues>(() => Object.create(null));
  const [error, setError] = useState<string | StartFieldError>();
  const [recovery, setRecovery] = useState(() => pendingStart(storageKey));
  const pending = typeof recovery === 'object' ? recovery : undefined;
  const [original, setOriginal] = useState<WorkflowStartRequest>();
  const [missing, setMissing] = useState(false);
  const [receipt, setReceipt] = useState<WorkflowStartReceipt>();

  const information = useRef<HTMLDivElement>(null);
  const primary = useRef<HTMLButtonElement>(null);
  const closeButton = useRef<HTMLButtonElement>(null);
  const step = receipt ? 'receipt' : pending ? 'verify' : preview ? 'input' : 'version';
  const focusedStep = useRef('version');

  // Wait until the next step's controls are enabled. Re-rendering the same
  // step (including cancelling a confirmation) must not reset field focus.
  useEffect(() => {
    if (lock.pending || focusedStep.current === step) return;
    focusedStep.current = step;
    if (step === 'version') return;
    const target = step === 'receipt'
      ? information.current?.querySelector('a') ?? closeButton.current
      : step === 'input'
        ? information.current?.querySelector<HTMLElement>('input:enabled, textarea:enabled') ?? primary.current
        : primary.current;
    target?.focus();
  }, [step, lock.pending]);

  if (typeof recovery === 'string') {
    const invalid = recovery === 'invalid';
    return <Modal open title="启动记录无法核对" maskClosable={false} onCancel={onClose}
      okText={invalid ? '清除损坏记录' : '重新读取'} cancelText="保留并关闭" okButtonProps={{ danger: invalid }}
      onOk={() => {
        if (invalid && clearStart(storageKey, 'invalid')) return onClose();
        const latest = pendingStart(storageKey);
        setError(latest === 'unavailable' ? '仍无法读取记录，请稍后重试。'
          : invalid && latest === 'invalid' ? '未能清除记录，请检查浏览器会话存储。' : undefined);
        setRecovery(latest);
      }}>
      <Alert showIcon type="warning" message={invalid
        ? '本标签页的启动记录已损坏，请先核对原流程是否已启动。清除记录不会取消原请求，重新启动可能造成重复执行。'
        : '无法读取浏览器会话存储，请检查存储设置后重新读取。原启动请求仍可能执行。'} />
      {typeof error === 'string' && <Alert type="error" message={error} />}
    </Modal>;
  }

  async function inspect() {
    if (!validStartCode(code.trim())) {
      return setError(new StartFieldError('flowCode', code.trim() ? `流程编码不能超过 ${maxStartCodeLength} 个字符` : '请输入流程编码'));
    }
    if (version && (!/^[1-9]\d*$/.test(version) || !validStartVersion(Number(version)))) {
      return setError(new StartFieldError('version', `请填写 1 至 ${maxStartVersion} 之间的整数版本号`));
    }
    const current = requests.begin('start');
    setError(undefined);
    try {
      const result = await previewWorkflowStart(code.trim());
      if (!current()) return;
      if (result.appId !== appId || result.tenantId !== tenantId) return setError('当前应用或租户已变化，请重新进入。');
      if (template && result.metadataScope !== template.metadataScope) {
        return setError('所选范围的版本未生效，请从工作流运行页检查当前租户实际使用的版本。');
      }
      if (version && Number(version) !== result.version) {
        const message = '当前有效版本为 v' + result.version + '，无法启动指定版本。';
        return setError(template ? message + '请刷新模板列表后重试。' : new StartFieldError('version', message + '请重新核对。'));
      }
      if (review?.stale) {
        const changed = incompatibleStartPaths(review.preview, result, values);
        if (changed.length) {
          const reset = await confirm({
            title: '启动参数已变化',
            content: <div style={{ overflowWrap: 'anywhere' }}>
              以下原输入与新声明不兼容，继续后将清除。可先选择“保留原输入”返回查看并复制，再按新声明重新填写。
              <ul style={{ maxHeight: '35vh', overflow: 'auto' }} tabIndex={0}>
                {changed.map(path => <li key={path}>{path}</li>)}
              </ul>
            </div>,
            okText: '按新版本填写', cancelText: '保留原输入', danger: true
          });
          if (!reset || !current()) return;
          const retained = { ...values };
          changed.forEach(path => { delete retained[path]; });
          setValues(retained);
        }
      }
      setReview({ preview: result, stale: false });
    } catch (cause) {
      if (!current()) return;
      const message = errorMessage(cause);
      setError(!template && cause instanceof ApiError && cause.code === 'WORKFLOW_TEMPLATE_NOT_FOUND'
        ? new StartFieldError('flowCode', message) : message);
    }
  }

  function accepted(result: WorkflowStartReceipt, request: PendingStart) {
    clearStart(storageKey, request);
    setReceipt(result);
    setRecovery(undefined);
    setError(undefined);
    onAccepted?.();
  }

  async function submit() {
    if (!preview) return;
    let command: WorkflowStartRequest;
    try {
      command = original ?? {
        requestId: crypto.randomUUID(), flowCode: preview.flowCode, version: preview.version,
        confirmationDigest: preview.confirmationDigest, input: buildStartInput(preview.fields, values)
      };
    } catch (cause) {
      return setError(cause instanceof StartFieldError ? cause : cause instanceof Error ? cause.message : '请检查启动参数');
    }
    const current = requests.begin('start');
    const confirmed = await confirm({
      title: '确认启动工作流？', content: <StartSummary preview={preview} />,
      okText: '确定启动', cancelText: '继续检查', danger: true
    });
    if (!confirmed || !current()) return;
    if (!rememberStart(storageKey, command)) {
      return setError('无法保存请求编号或已有待核对的请求。请检查浏览器会话存储后重新打开。');
    }
    setError(undefined);
    setMissing(false);
    try {
      const result = await submitWorkflowStart(command);
      if (current()) accepted(result, command);
    } catch (cause) {
      if (!current()) return;
      if (!pending && cause instanceof ApiError && [400, 401, 403, 404, 409, 422].includes(cause.status ?? 0)
          && cause.code !== 'WORKFLOW_START_REQUEST_CONFLICT') {
        clearStart(storageKey, command);
        if (cause.code === 'WORKFLOW_TEMPLATE_BINDING_INVALID' || cause.status === 404) setReview({ preview, stale: true });
        const details = cause.details;
        if (cause.code === 'WORKFLOW_START_INPUT_INVALID' && details && typeof details === 'object' && 'field' in details
            && typeof details.field === 'string' && preview.fields.some(field => field.path === details.field)) {
          setError(new StartFieldError(details.field, errorMessage(cause)));
        } else setError(errorMessage(cause));
        return;
      }
      setRecovery(command);
      setOriginal(command);
    }
  }

  async function verify() {
    if (!pending) return;
    const current = requests.begin('start');
    setMissing(false);
    setError(undefined);
    try {
      const result = await findWorkflowStart(pending);
      if (current()) accepted(result, pending);
    } catch (cause) {
      if (!current()) return;
      if (cause instanceof ApiError && cause.code === 'WORKFLOW_START_NOT_FOUND') {
        setMissing(true);
        setError('暂未查到回执，原请求可能仍在处理中。请稍后再次核对。');
      } else setError('未能核对结果，请检查网络和权限后重试。');
    }
  }

  async function forget() {
    if (!pending) return;
    if (await confirm({ title: '结束核对？', content: '这不会取消原请求。请先记下请求编号，重新启动可能造成重复执行。',
      okText: '结束核对', cancelText: '继续核对', danger: true })) {
      if (clearStart(storageKey, pending)) onClose();
      else setError('核对记录已变化或无法清除，请检查浏览器会话存储后重新打开。');
    }
  }

  async function close() {
    if (lock.isLocked()) return;
    if (!receipt && Object.keys(values).length && !await confirm({
      title: '放弃本次填写？', content: pending ? '仅保留核对结果所需的请求编号和版本信息，原请求仍可能执行。' : '已填写的启动参数将被清除。',
      okText: '放弃填写', cancelText: '继续填写', danger: true
    })) return;
    onClose();
  }

  const action = (label: string, perform: () => Promise<void>) =>
    <Button ref={primary} type="primary" loading={lock.pending} aria-label={label} aria-busy={lock.pending}
      onClick={() => void lock.run(perform)}>{label}</Button>;
  return <Modal open title="启动工作流" width={600} maskClosable={false} keyboard={!lock.pending} closable={!lock.pending}
    onCancel={() => void close()} footer={<Space wrap>
      <Button ref={closeButton} disabled={lock.pending} onClick={() => void close()}>关闭</Button>
      {!receipt && (pending ? <>
        {missing && <Button disabled={lock.pending} onClick={() => void lock.run(forget)}>结束核对</Button>}
        {missing && original && <Button disabled={lock.pending} onClick={() => void lock.run(submit)}>重试原请求</Button>}
        {action('核对结果', verify)}
      </> : preview ? action('确认启动', submit) : action('检查版本', inspect))}
    </Space>}>
    <Space ref={information} direction="vertical" size={16} role="region" aria-label="工作流启动信息"
      tabIndex={lock.pending || review || pending || receipt ? 0 : undefined}
      style={{ width: '100%', maxHeight: '60vh', overflow: 'auto', overflowWrap: 'anywhere' }}>
      {receipt ? <>
        <Alert type="success" showIcon message="工作流已启动" description={receipt.flowCode + ' · v' + receipt.version + ' · 运行 ID ' + receipt.runId} />
        {canRead && <Link to={'/platform/workflow-runs/' + receipt.runId + '/runtime'}>查看运行详情</Link>}
      </> : pending ? <>
        <Alert type="warning" showIcon message="启动结果待核对" description="请先核对原请求，避免重复执行。关闭后可在本标签页重新进入核对。" />
        <Typography.Text>{pending.flowCode} · v{pending.version} · 请求编号 {pending.requestId}</Typography.Text>
      </> : <Form layout="vertical" component={false} disabled={lock.pending}>
        {preview ? <>
          <StartSummary preview={preview} onRevise={template ? undefined : () => {
            setError(undefined);
            setReview({ preview, stale: true });
          }} />
          <WorkflowStartFields fields={preview.fields} values={values} pending={lock.pending}
            error={error instanceof StartFieldError ? error : undefined}
            onChange={(draft, path) => {
              setValues(draft);
              if (!(error instanceof StartFieldError) || error.path === path) setError(undefined);
            }} />
        </> : <WorkflowStartVersionFields code={code} version={version} readOnly={!!template} pending={lock.pending}
          previous={review?.preview} values={values} onInspect={() => void lock.run(inspect)}
          error={error instanceof StartFieldError ? error : undefined}
          onChange={(field, value) => {
            if (field === 'flowCode') setCode(value);
            else setVersion(value);
            if (!(error instanceof StartFieldError) || field === error.path) setError(undefined);
          }} />}
      </Form>}
      {typeof error === 'string' && <div role="alert" ref={node => node?.scrollIntoView?.({ block: 'nearest' })}>
        <Alert type="error" showIcon message={error} />
      </div>}
    </Space>
  </Modal>;
}
