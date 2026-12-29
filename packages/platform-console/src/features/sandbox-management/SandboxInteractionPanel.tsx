import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { confirmCancelProps } from '../../shared/design/confirmCancelProps';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import {
  Alert,
  Button,
  Form,
  Input,
  InputNumber,
  Select,
  Space,
  Switch,
  Typography
} from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { SandboxInstanceStatus } from '../../entities/sandbox/types';
import type {
  SandboxFileActionRequest,
  SandboxPortActionRequest,
  SandboxProcessActionRequest
} from '../../shared/api/sandboxApi';
import {
  sandboxFileAction,
  sandboxPortAction,
  sandboxProcessAction,
  startSandboxProcess
} from '../../shared/api/sandboxApi';
import {
  createSandboxOutputDecoder,
  decodeSandboxBytes,
  encodeSandboxText
} from './sandboxOutput';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { isInternalId } from '../../shared/utils/internalId';
import { processFieldBounds, validByteOffset, validPortPath, workspacePath } from './sandboxInteractionValidation';
import { useSandboxAction } from './useSandboxAction';

type Props = {
  sandboxId: string;
  status?: SandboxInstanceStatus;
  active: boolean;
  canExecute?: boolean;
  onOperation: (id: string) => void;
};
const previewStyle = {
  maxHeight: 320,
  overflow: 'auto',
  whiteSpace: 'pre-wrap',
  overflowWrap: 'anywhere' as const
};
const key = () => `sandbox-console-${crypto.randomUUID()}`;

export function SandboxInteractionPanel(props: Props) {
  const [tab, setTab] = useState('process');
  const terminal = ['TERMINATED', 'EXPIRED', 'FAILED'].includes(props.status ?? '');
  const unavailableNotice = terminal
    ? '当前沙箱已结束，请新建实例继续操作；历史操作结果仍可查看。'
    : props.status === 'PAUSED'
      ? '当前沙箱已暂停，请先恢复后再操作；历史操作结果仍可查看。'
      : props.status && props.status !== 'RUNNING'
        ? '当前沙箱正在处理状态变更，请等待状态更新；历史操作结果仍可查看。'
        : '当前沙箱暂不可执行操作；历史操作结果仍可查看。';
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {props.canExecute === false && (
        <Alert
          type="info"
          showIcon
          message={unavailableNotice}
        />
      )}
      <ConsoleTabs tabListLabel="沙箱交互工具"
        activeKey={tab}
        onChange={setTab}
        items={[
          {
            key: 'process',
            label: '命令与输出',
            children: (
              <ProcessPanel
                {...props}
                active={props.active && tab === 'process'}
              />
            )
          },
          {
            key: 'files',
            label: '文件',
            children: (
              <FilePanel {...props} active={props.active && tab === 'files'} />
            )
          },
          {
            key: 'ports',
            label: '端口访问',
            children: (
              <PortPanel {...props} active={props.active && tab === 'ports'} />
            )
          }
        ]}
      />
    </Space>
  );
}

function ActionStatus({
  action,
  onOperation
}: {
  action: ReturnType<typeof useSandboxAction>;
  onOperation: Props['onOperation'];
}) {
  const operationLink = useRef<HTMLButtonElement>(null);
  const error = useRef<HTMLDivElement>(null);
  const submissionFailed = !action.operationId && !!action.notice;
  useLayoutEffect(() => {
    if (action.operationId || submissionFailed) {
      focusDrawerResult(operationLink.current ?? error.current);
    }
  }, [action.operationId, submissionFailed]);

  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {action.notice && (
        <div ref={error} tabIndex={-1}>
          <Alert showIcon type="warning" message={action.notice} />
        </div>
      )}
      {action.operationId && (
        <Space>
          <Typography.Text>
            {action.busy
              ? '操作进行中，当前页自动更新'
              : action.result?.operation.status === 'SUCCEEDED'
                ? '操作已完成'
                : '请核对操作结果'}
          </Typography.Text>
          <Button ref={operationLink} type="link" onClick={() => onOperation(action.operationId!)}>
            查看操作 {action.operationId}
          </Button>
        </Space>
      )}
    </Space>
  );
}

const workspacePathRule = {
  validator: (_: unknown, value?: string) =>
    !value?.trim() || workspacePath(value)
      ? Promise.resolve()
      : Promise.reject(new Error('请输入规范的工作区相对路径'))
};

function ProcessPanel({
  sandboxId,
  active,
  onOperation,
  canExecute = true
}: Props) {
  const [form] = Form.useForm();
  const pty = Form.useWatch('pty', form);
  const [processId, setProcessId] = useState('');
  const [input, setInput] = useState('');
  const [inputOffset, setInputOffset] = useState('0');
  const [stdout, setStdout] = useState('');
  const [stderr, setStderr] = useState('');
  const [outputNotice, setOutputNotice] = useState<string>();
  const processValid = isInternalId(processId);
  const validOffset = validByteOffset(inputOffset);
  const inputBytes = new TextEncoder().encode(input).byteLength;
  const tooLarge = inputBytes > 65536;
  const cursor = useRef<string>();
  const pendingInput = useRef<{ operationId: string; nextOffset: string }>();
  const decoder = useRef(createSandboxOutputDecoder());
  const rendered = useRef<string>();
  const action = useSandboxAction(sandboxId, active, canExecute);
  const blocked = action.busy || !canExecute;
  useEffect(() => {
    const result = action.result;
    if (
      !result ||
      result.operation.status !== 'SUCCEEDED' ||
      rendered.current === result.operation.operationId
    )
      return;
    rendered.current = result.operation.operationId;
    if (pendingInput.current?.operationId === result.operation.operationId) {
      setInputOffset(pendingInput.current.nextOffset);
      setInput('');
      pendingInput.current = undefined;
    }
    if (result.result?.payloadKind !== 'PROCESS_ATTACHMENT') return;
    const payload = result.result.payload;
    const text = decoder.current.read({
      stdoutBase64: String(payload.stdoutBase64 ?? ''),
      stderrBase64: String(payload.stderrBase64 ?? ''),
      eof: payload.eof === true,
      gap: payload.gap === true
    });
    setStdout((current) => (current + text.stdout).slice(-262144));
    setStderr((current) => (current + text.stderr).slice(-262144));
    cursor.current =
      typeof payload.nextCursor === 'string' ? payload.nextCursor : undefined;
    setOutputNotice(
      payload.gap
        ? '部分历史输出已不可用，已从可读位置继续。'
        : payload.truncated
          ? '输出已达到上限并永久截断；超出上限的内容无法继续读取。'
          : payload.eof
            ? '输出已结束。'
            : '进程尚未结束，可继续读取输出。'
    );
  }, [action.result]);
  function selectProcess(id: string) {
    setProcessId(id);
    cursor.current = undefined;
    setInputOffset('0');
    setInput('');
    pendingInput.current = undefined;
    decoder.current = createSandboxOutputDecoder();
    setStdout('');
    setStderr('');
    setOutputNotice(undefined);
  }
  const processAction = (
    request: Omit<SandboxProcessActionRequest, 'idempotencyKey'>
  ) =>
    action.run(() =>
      sandboxProcessAction(sandboxId, processId, {
        ...request,
        idempotencyKey: key()
      })
    );
  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Form
        scrollToFirstError={{ focus: true, block: 'center', scrollMode: 'always' }} form={form}
        layout="vertical"
        disabled={blocked}
        initialValues={{
          cwd: '.',
          timeoutSeconds: 60,
          memoryMib: 256,
          cpuCount: 1,
          outputBytes: 262144,
          pty: false
        }}
        onFinish={(values) =>
          void action.run(async () => {
            const process = await startSandboxProcess(sandboxId, {
              ...values,
              timeoutSeconds: String(values.timeoutSeconds),
              outputBytes: String(values.outputBytes),
              memoryMib: String(values.memoryMib),
              args: values.args ? values.args.split('\n') : [],
              idempotencyKey: key()
            });
            selectProcess(process.processId);
            return process;
          })
        }
      >
        <Form.Item
          name="executable"
          label="可执行程序"
          rules={[{ required: true, whitespace: true }]}
        >
          <Input placeholder="/usr/bin/python3" />
        </Form.Item>
        <Form.Item name="args" label="参数（每行一个）">
          <Input.TextArea rows={2} placeholder={'-c\nprint("hello")'} />
        </Form.Item>
        <Space wrap align="start">
          <Form.Item name="cwd" label="工作目录" rules={[{ required: true, whitespace: true }, workspacePathRule]}>
            <Input />
          </Form.Item>
          <IntegerFormItem name="timeoutSeconds" label="超时（秒）" {...processFieldBounds.timeoutSeconds} />
          <IntegerFormItem name="memoryMib" label="内存（MiB）" {...processFieldBounds.memoryMib} />
          <IntegerFormItem name="cpuCount" label="CPU" {...processFieldBounds.cpuCount} />
          <IntegerFormItem name="outputBytes" label="输出上限（字节）" {...processFieldBounds.outputBytes} />
          <Form.Item name="pty" label="交互终端" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Space>
        <Button type="primary" htmlType="submit" loading={action.busy}>
          启动进程
        </Button>
      </Form>
      <Space wrap>
        <Typography.Text>当前进程：{processId || '未选择'}</Typography.Text>
        <Input
          aria-label="进程 ID"
          aria-invalid={!!processId && !processValid}
          placeholder="也可输入已有进程 ID"
          value={processId}
          disabled={blocked}
          onChange={(event) => {
            action.reset();
            selectProcess(event.target.value);
          }}
        />
      </Space>
      {processId && !processValid && (
        <Typography.Text type="danger" role="alert">请输入有效的进程 ID</Typography.Text>
      )}
      <Space wrap>
        <Button
          disabled={blocked || !processValid}
          onClick={() =>
            void processAction({
              action: 'OUTPUT',
              cursor: cursor.current,
              maxBytes: 65536,
              pty: Boolean(pty)
            })
          }
        >
          读取输出
        </Button>
        <Button
          disabled={blocked || !processValid}
          onClick={() => void processAction({ action: 'INSPECT' })}
        >
          检查进程
        </Button>
        <Button
          danger
          disabled={blocked || !processValid}
          onClick={() => void processAction({ action: 'KILL' })}
        >
          终止进程
        </Button>
      </Space>
      <Input.TextArea
        aria-label="标准输入"
        aria-invalid={tooLarge}
        placeholder="要发送的标准输入"
        value={input}
        onChange={(event) => setInput(event.target.value)}
        rows={2}
        disabled={blocked || !processValid}
      />
      {tooLarge && (
        <Typography.Text type="danger" role="alert">标准输入不能超过 65536 字节</Typography.Text>
      )}
      {!validOffset && (
        <Typography.Text type="danger" role="alert">请输入有效的输入字节偏移</Typography.Text>
      )}
      <Space wrap>
        <Input
          aria-label="输入字节偏移"
          aria-invalid={!validOffset}
          value={inputOffset}
          onChange={(event) => setInputOffset(event.target.value)}
          disabled={blocked || !processValid}
          style={{ width: 140 }}
        />
        <Button
          disabled={blocked || !processValid || !input || !validOffset || tooLarge}
          onClick={() =>
            void action.run(async () => {
              const result = await sandboxProcessAction(sandboxId, processId, {
                action: 'INPUT',
                idempotencyKey: key(),
                inputBase64: encodeSandboxText(input),
                inputOffset
              });
              pendingInput.current = {
                operationId: result.operationId,
                nextOffset: String(BigInt(inputOffset) + BigInt(inputBytes))
              };
              return result;
            })
          }
        >
          发送输入
        </Button>
        <Button
          disabled={blocked || !processValid}
          onClick={() => void processAction({ action: 'CLOSE_INPUT' })}
        >
          关闭输入
        </Button>
        <Button
          disabled={blocked || !processValid}
          onClick={() =>
            void processAction({ action: 'SIGNAL', signal: 'INT' })
          }
        >
          中断进程
        </Button>
      </Space>
      <Form<{ columns: number; rows: number }>
        layout="vertical"
        scrollToFirstError={{ focus: true, block: 'center', scrollMode: 'always' }}
        initialValues={{ columns: 100, rows: 30 }}
        onFinish={({ columns, rows }) => {
          if (!blocked && processValid && pty) void processAction({ action: 'RESIZE', columns, rows });
        }}
      >
        <Space wrap align="start" size={12}>
          <IntegerFormItem name="columns" label="终端列数" {...processFieldBounds.columns}
            style={{ width: 148, marginBottom: 0 }}
            inputProps={{ 'aria-label': '终端列数', disabled: blocked, style: { width: '100%' } }} />
          <IntegerFormItem name="rows" label="终端行数" {...processFieldBounds.rows}
            style={{ width: 148, marginBottom: 0 }}
            inputProps={{ 'aria-label': '终端行数', disabled: blocked, style: { width: '100%' } }} />
          <Form.Item label=" " style={{ marginBottom: 0 }}>
            <Button htmlType="submit" disabled={blocked || !processValid || !pty}>
              调整终端
            </Button>
          </Form.Item>
        </Space>
      </Form>
      <ActionStatus action={action} onOperation={onOperation} />
      {outputNotice && (
        <Typography.Text type="secondary">
          {outputNotice} 页面最多保留最近 256 KiB 文本。
        </Typography.Text>
      )}
      <Typography.Text>标准输出</Typography.Text>
      <pre aria-label="标准输出" style={previewStyle}>
        {stdout || '暂无输出'}
      </pre>
      <Typography.Text>标准错误</Typography.Text>
      <pre aria-label="标准错误" style={previewStyle}>
        {stderr || '暂无错误输出'}
      </pre>
    </Space>
  );
}

function FilePanel({
  sandboxId,
  active,
  onOperation,
  canExecute = true
}: Props) {
  const { modal, feedbackError } = usePageFeedback();
  const [form] = Form.useForm();
  const command = Form.useWatch('action', form);
  const modification = useRef('');
  const [preview, setPreview] = useState('');
  const [previewNotice, setPreviewNotice] = useState<string>();
  const action = useSandboxAction(sandboxId, active, canExecute);
  useEffect(() => {
    const result = action.result?.result;
    setPreviewNotice(undefined);
    if (!result) {
      setPreview('');
      return;
    }
    if (result.payloadKind === 'EMPTY') {
      setPreview(modification.current);
      return;
    }
    if (result.payloadKind === 'FILE_READ') {
      const bytes = decodeSandboxBytes(
        String(result.payload.bytesBase64 ?? '')
      );
      const text = new TextDecoder().decode(bytes);
      setPreview(text);
      form.setFieldValue('contents', '');
      if (
        result.payload.eof !== true ||
        String(result.payload.offset) !== '0'
      ) {
        setPreviewNotice(
          '仅为文件分块预览，未载入完整覆盖编辑器；请勿将该分块作为整个文件保存。'
        );
      } else {
        try {
          form.setFieldValue('contents', new TextDecoder('utf-8', { fatal: true }).decode(bytes));
        } catch {
          setPreviewNotice(
            '内容不是有效 UTF-8 文本，未载入编辑器；请使用二进制文件接口。'
          );
        }
      }
    } else setPreview(JSON.stringify(result.payload, null, 2));
  }, [action.result, form]);
  const execute = async (values: {
    action: SandboxFileActionRequest['action'];
    path: string;
    targetPath?: string;
    offset?: string;
    recursive?: boolean;
    contents?: string;
  }) => {
    const { action: type, path, targetPath, recursive, contents = '' } = values;
    const description = {
      WRITE: `完整覆盖文件：${path}`,
      MOVE: `移动：${path} → ${targetPath}`,
      REMOVE: `${recursive ? '递归删除' : '删除'}：${path}`,
      MKDIR: `创建目录：${path}`
    };
    const summary = type === 'READ' || type === 'LIST' || type === 'STAT' ? '' : description[type];
    const submit = async () => {
      modification.current = summary;
      const digest =
        values.action === 'WRITE'
          ? Array.from(
              new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(contents))),
              (byte) => byte.toString(16).padStart(2, '0')
            ).join('')
          : undefined;
      return sandboxFileAction(sandboxId, {
        action: type,
        path,
        ...(type === 'MOVE' ? { targetPath } : {}),
        ...(type === 'MKDIR' || type === 'REMOVE' ? { recursive } : {}),
        idempotencyKey: key(),
        offset: type === 'READ' ? values.offset || '0' : '0',
        maxBytes: 65536,
        ...(values.action === 'WRITE'
          ? {
              bytesBase64: encodeSandboxText(contents),
              finalChunk: true,
              finalDigest: `sha256:${digest}`
            }
          : {})
      });
    };
    if (['REMOVE', 'MOVE', 'WRITE'].includes(values.action))
      modal.confirm({
        title: '确认修改沙箱文件？',
        content: summary,
        ...confirmCancelProps(),
        onOk: () => action.run(submit)
      });
    else await action.run(submit);
  };
  return <>{feedbackError}{(
    <Space direction="vertical" style={{ width: '100%' }}>
      <Form
        scrollToFirstError={{ focus: true, block: 'center', scrollMode: 'always' }} form={form}
        layout="vertical"
        disabled={action.busy || !canExecute}
        initialValues={{
          action: 'LIST',
          path: '.',
          offset: '0',
          recursive: false
        }}
        onValuesChange={(changed) => {
          if ('action' in changed) form.setFields([{ name: 'contents', errors: [] }]);
          if (!('contents' in changed)) action.reset();
        }}
        onFinish={(values) => void execute(values)}
      >
        <Form.Item name="action" label="文件操作">
          <Select
            options={[
              { value: 'LIST', label: '列出目录' },
              { value: 'STAT', label: '文件信息' },
              { value: 'READ', label: '读取文件' },
              { value: 'WRITE', label: '写入文件' },
              { value: 'MKDIR', label: '创建目录' },
              { value: 'MOVE', label: '移动文件' },
              { value: 'REMOVE', label: '删除文件' }
            ]}
          />
        </Form.Item>
        <Form.Item
          name="path"
          label="文件路径"
          dependencies={['action']}
          rules={[
            { required: true, whitespace: true },
            workspacePathRule,
            ({ getFieldValue }) => ({
              validator: (_, value) =>
                value === '.' && !['LIST', 'STAT'].includes(getFieldValue('action'))
                  ? Promise.reject(new Error('请输入工作区内的文件或目录路径'))
                  : Promise.resolve()
            })
          ]}
        >
          <Input />
        </Form.Item>
        {command === 'MOVE' && (
          <Form.Item
            name="targetPath"
            label="目标路径（移动时必填）"
            preserve={false}
            rules={[
              { required: true, whitespace: true, message: '请输入目标路径' },
              workspacePathRule,
              { pattern: /^(?!\.$)/, message: '不能移动到工作区根路径' }
            ]}
          >
            <Input />
          </Form.Item>
        )}
        {command === 'READ' && (
          <Form.Item
            name="offset"
            label="读取偏移（字节）"
            preserve={false}
            rules={[{
              validator: (_, value) =>
                !value || validByteOffset(value)
                  ? Promise.resolve()
                  : Promise.reject(new Error('请输入有效的读取字节偏移'))
            }]}
          >
            <Input />
          </Form.Item>
        )}
        {(command === 'MKDIR' || command === 'REMOVE') && (
          <Form.Item name="recursive" label="递归目录" valuePropName="checked"
            key={command} preserve={false}>
            <Switch />
          </Form.Item>
        )}
        <Form.Item
          name="contents"
          validateTrigger="onChange"
          rules={[({ getFieldValue }) => ({
            validator: (_, value) =>
              getFieldValue('action') === 'WRITE' && new TextEncoder().encode(value ?? '').length > 65536
                ? Promise.reject(new Error('单次编辑最多 64 KiB，请分块或通过业务文件入口上传。'))
                : Promise.resolve()
          })]}
        >
          <Input.TextArea
            aria-label="文件编辑内容"
            rows={5}
            placeholder="写入会完整覆盖文件；读取只显示当前 64 KiB 分块"
          />
        </Form.Item>
        <Button type="primary" htmlType="submit" loading={action.busy}>
          执行文件操作
        </Button>
      </Form>
      <ActionStatus action={action} onOperation={onOperation} />
      {previewNotice && (
        <Alert type="warning" showIcon message={previewNotice} />
      )}
      {preview && (
        <pre aria-label="文件结果" style={previewStyle}>
          {preview}
        </pre>
      )}
    </Space>
  )}</>;
}

function PortPanel({
  sandboxId,
  active,
  onOperation,
  canExecute = true
}: Props) {
  const [port, setPort] = useState<number | null>(8080);
  const [leaseId, setLeaseId] = useState('');
  const [path, setPath] = useState('/');
  const action = useSandboxAction(sandboxId, active, canExecute);
  const blocked = action.busy || !canExecute;
  const validPath = validPortPath(path);
  const hasLease = !!leaseId.trim();
  const validPort = port !== null && Number.isInteger(port) && port >= 1 && port <= 65535;
  const revoked = action.result?.operation.operationType === 'PORT_REVOKE'
    && action.result.operation.status === 'SUCCEEDED';
  useEffect(() => {
    if (revoked) {
      setLeaseId('');
      return;
    }
    const lease = action.result?.result?.payload.leaseId;
    if (typeof lease === 'string') setLeaseId(lease);
  }, [action.result, revoked]);
  const submit = (request: Omit<SandboxPortActionRequest, 'idempotencyKey'>) =>
    action.run(() =>
      sandboxPortAction(sandboxId, { ...request, idempotencyKey: key() })
    );
  const payload = action.result?.result?.payload;
  const body =
    typeof payload?.bodyBase64 === 'string'
      ? new TextDecoder().decode(decodeSandboxBytes(payload.bodyBase64))
      : undefined;
  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Alert
        type="info"
        showIcon
        message="端口请求经服务端授权代理。响应按文本预览，不执行远端 HTML 或脚本。"
      />
      <Space>
        <InputNumber
          aria-label="沙箱端口"
          disabled={blocked}
          aria-invalid={!validPort}
          value={port}
          onChange={setPort}
        />
        <Button
          disabled={blocked || !validPort}
          onClick={() =>
            validPort && void submit({
              action: 'EXPOSE',
              port,
              protocol: 'http',
              ttlSeconds: '300'
            })
          }
        >
          暴露端口
        </Button>
      </Space>
      {!validPort && (
        <Typography.Text type="danger" role="alert">端口须为 1 至 65535 之间的整数</Typography.Text>
      )}
      <label htmlFor="sandbox-port-lease">端口租约 ID</label>
      <Input
        id="sandbox-port-lease"
        value={leaseId}
        disabled={blocked}
        onChange={(event) => {
          action.reset();
          setLeaseId(event.target.value);
        }}
      />
      <label htmlFor="sandbox-port-path">请求路径</label>
      <Input
        id="sandbox-port-path"
        value={path}
        disabled={blocked}
        aria-invalid={!validPath}
        onChange={(event) => {
          if (action.result?.operation.operationType === 'PORT_REQUEST') action.reset();
          setPath(event.target.value);
        }}
        placeholder="/health"
      />
      {!validPath && (
        <Typography.Text type="danger" role="alert">
          请输入以单个 / 开头的有效请求路径，不含域名、片段或相对目录
        </Typography.Text>
      )}
      <Space>
        <Button
          type="primary"
          disabled={blocked || !hasLease || !validPath}
          onClick={() =>
            void submit({
              action: 'REQUEST',
              leaseId,
              method: 'GET',
              pathWithQuery: path,
              maxResponseBytes: 65536
            })
          }
        >
          访问端口
        </Button>
        <Button
          disabled={blocked || !hasLease}
          onClick={() => void submit({ action: 'RESOLVE', leaseId })}
        >
          检查租约
        </Button>
        <Button
          danger
          disabled={blocked || !hasLease}
          onClick={() => void submit({ action: 'REVOKE', leaseId })}
        >
          撤销租约
        </Button>
      </Space>
      <ActionStatus action={action} onOperation={onOperation} />
      {revoked && <Typography.Text role="status">端口租约已撤销</Typography.Text>}
      {payload && !revoked && (
        <pre style={previewStyle}>
          {body !== undefined
            ? `HTTP ${payload.statusCode}\n${JSON.stringify(payload.headers, null, 2)}`
            : JSON.stringify(payload, null, 2)}
        </pre>
      )}
      {body !== undefined && (
        <pre aria-label="端口响应" style={previewStyle}>
          {body}
        </pre>
      )}
    </Space>
  );
}
