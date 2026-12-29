import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { authoringTool } from '../tool-flow/fileParseToolFlowAuthoringFixtures';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { ApiError, type BlobResponse } from '../../../shared/api/httpClient';
import type { FileParsingToolDebugApi, ToolDebugCapability, ToolDebugRun } from '../../../shared/api/fileParsingToolDebugApi';
import { FileParseToolDebugDrawer } from './FileParseToolDebugDrawer';

const capability: ToolDebugCapability = { toolCode: 'fixture.read', toolVersion: '1', implementationDigest: authoringTool.descriptor.implementationDigest, supported: true, unavailableReason: null, inputKind: 'JSON', contentTypes: [], maximumInputBytes: '1024', inputSchema: { type: 'object' }, parameterSchema: { type: 'object' }, requiresOutputSchema: false, targetKinds: [] };
const run: ToolDebugRun = { runId: '9007199254740993', sessionId: '2', asyncJobId: '3', toolCode: 'fixture.read', toolVersion: '1', state: 'SUCCEEDED', createdAt: '2026-11-06T00:00:00Z', startedAt: null, finishedAt: null, elapsedMillis: 2, resultAvailable: true, errorCode: null, errorMessage: null, artifacts: [] };
function transport(): FileParsingToolDebugApi { return { expressionProviders: vi.fn().mockResolvedValue([]), capabilities: vi.fn().mockResolvedValue(capability), createSession: vi.fn().mockResolvedValue({ sessionId: '2', toolCode: 'fixture.read', toolVersion: '1', implementationDigest: authoringTool.descriptor.implementationDigest, expiresAt: '2099-01-01T00:00:00Z', upload: { filePurpose: 'TOOL_DEBUG', bizType: 'TOOL_DEBUG_SESSION', bizId: '2', bizRole: 'INPUT' } }), upload: vi.fn(), submit: vi.fn().mockResolvedValue(run), run: vi.fn().mockResolvedValue(run), output: vi.fn().mockResolvedValue(parseJsonSource('{"amount":9007199254740993.123456789}')), artifact: vi.fn(), targets: vi.fn().mockResolvedValue([]) }; }
function subject(api: FileParsingToolDebugApi, props: Partial<Parameters<typeof FileParseToolDebugDrawer>[0]> = {}) { return <FileParseToolDebugDrawer tool={authoringTool} identity="session-a" canExecute canRead api={api} onClose={() => {}} {...props} />; }
afterEach(cleanup);
it('keeps unavailable exact versions visible and never creates a session', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, supported: false, unavailableReason: '此精确版本不支持独立调试' });
  renderWithDesign(subject(api));
  expect(await screen.findByText('此精确版本不支持独立调试')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
  expect(api.createSession).not.toHaveBeenCalled();
});
it('renders source output and blocks synchronous double submission', async () => {
  const api = transport(); let finish!: (value: ToolDebugRun) => void;
  vi.mocked(api.submit).mockImplementation(() => new Promise<ToolDebugRun>(resolve => { finish = resolve; }));
  renderWithDesign(subject(api));
  const button = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(button).toBeEnabled());
  fireEvent.click(button); fireEvent.click(button);
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(1));
  await act(async () => finish(run));
  expect(await screen.findByText(/9007199254740993.123456789/)).toBeInTheDocument();
});
it('retains the command and idempotency key after a lost acceptance response', async () => {
  const api = transport(); vi.mocked(api.submit).mockRejectedValueOnce(new ApiError('network', '连接中断'));
  renderWithDesign(subject(api));
  const button = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(button).toBeEnabled());
  await userEvent.click(button);
  await userEvent.click(await screen.findByRole('button', { name: '查回本次运行' }));
  expect(await screen.findByText(/9007199254740993.123456789/)).toBeInTheDocument();
  expect(vi.mocked(api.submit).mock.calls[0]?.[1]).toEqual(vi.mocked(api.submit).mock.calls[1]?.[1]);
});
it('preserves editable input after validation rejection and shows UNKNOWN without rerunning', async () => {
  const api = transport(); vi.mocked(api.submit).mockRejectedValueOnce(new ApiError('validation', '参数超出范围', 400)).mockResolvedValueOnce({ ...run, state: 'UNKNOWN', resultAvailable: false });
  renderWithDesign(subject(api));
  const button = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(button).toBeEnabled());
  await userEvent.click(button); expect(await screen.findByText('参数超出范围')).toBeInTheDocument();
  await userEvent.click(screen.getAllByText('JSON 源码')[0]);
  fireEvent.change(screen.getByRole('textbox', { name: '测试输入 JSON 源码' }), { target: { value: '{"x":1}' } });
  expect(screen.queryByText('参数超出范围')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '执行工具' })).toBeEnabled();
  await userEvent.click(screen.getByRole('button', { name: '执行工具' }));
  expect(await screen.findByText('结果未知')).toBeInTheDocument();
  expect(api.submit).toHaveBeenCalledTimes(2); expect(api.output).not.toHaveBeenCalled();
});
it('accepts with execute-only permission but never reads status or output', async () => {
  const api = transport(); renderWithDesign(subject(api, { canRead: false }));
  const button = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(button).toBeEnabled());
  await userEvent.click(button);
  expect(await screen.findByText('已受理，运行编号：9007199254740993')).toBeInTheDocument();
  expect(api.run).not.toHaveBeenCalled(); expect(api.output).not.toHaveBeenCalled();
});
it('discards all phases from an old identity and requires confirmation before discarding edits', async () => {
  const api = transport(); let finish!: (value: ToolDebugRun) => void;
  vi.mocked(api.submit).mockImplementationOnce(() => new Promise<ToolDebugRun>(resolve => { finish = resolve; }));
  const view = renderWithDesign(subject(api));
  const button = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(button).toBeEnabled());
  await userEvent.click(button);
  view.rerender(subject(api, { identity: 'session-b' }));
  await act(async () => finish({ ...run, errorMessage: '旧会话错误' }));
  expect(screen.queryByText('旧会话错误')).not.toBeInTheDocument();
  expect(screen.queryByText(/9007199254740993.123456789/)).not.toBeInTheDocument();
  await userEvent.click(screen.getAllByText('JSON 源码')[0]);
  fireEvent.change(screen.getByRole('textbox', { name: '测试输入 JSON 源码' }), { target: { value: '{"x":1}' } });
  await userEvent.click(within(screen.getByRole('dialog', { name: /在线调试/ })).getAllByRole('button', { name: '关闭' }).at(-1)!);
  expect(await screen.findByRole('dialog', { name: '放弃未提交的输入？' })).toBeInTheDocument();
});

it('previews JSON artifacts only after a protected content request', async () => {
  const api = transport(); vi.mocked(api.submit).mockResolvedValue({ ...run, artifacts: [{ artifactId: '11', role: 'EXTRACTED_JSON', filename: 'output.json', contentType: 'application/json', sizeBytes: '30', checksumSha256: 'a'.repeat(64) }] });
  const blob = new Blob(['{"protected":"preview value"}'], { type: 'application/json' });
  Object.defineProperty(blob, 'text', { value: async () => '{"protected":"preview value"}' });
  let finish!: () => void;
  vi.mocked(api.artifact).mockImplementationOnce(() => new Promise<BlobResponse>(resolve => {
    finish = () => resolve({ blob, contentType: 'application/json' });
  }));
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(screen.queryByText(/preview value/)).not.toBeInTheDocument();
  const preview = await screen.findByRole('button', { name: '预览 output.json' });
  await userEvent.click(preview);
  expect(preview).toBeEnabled();
  expect(preview).toHaveFocus();
  expect(screen.getByRole('button', { name: '下载 output.json' })).toBeDisabled();
  await userEvent.click(preview);
  expect(api.artifact).toHaveBeenCalledTimes(1);
  await act(async () => finish());
  expect(await screen.findByText(/preview value/)).toBeInTheDocument();
});

it('uploads a permitted file through the session owner and rejects an incompatible MIME before upload', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, inputKind: 'FILE', contentTypes: ['application/pdf'], maximumInputBytes: '100' });
  vi.mocked(api.upload).mockResolvedValue({ fileCode: 'owned-input', originalFilename: 'input.pdf', contentType: 'application/pdf', sizeBytes: '5', checksumSha256: 'b'.repeat(64), status: 'AVAILABLE' });
  const { container } = renderWithDesign(subject(api));
  await screen.findByRole('button', { name: '选择并上传文件' });
  const input = container.ownerDocument.querySelector('input[type=file]')!;
  fireEvent.change(input, { target: { files: [new File(['wrong'], 'bad.png', { type: 'image/png' })] } });
  expect(await screen.findByText('文件类型不符合此工具要求')).toBeInTheDocument(); expect(api.upload).not.toHaveBeenCalled();
  fireEvent.change(container.ownerDocument.querySelector('input[type=file]')!, { target: { files: [new File(['valid'], 'input.pdf', { type: 'application/pdf' })] } });
  expect(await screen.findByText(/input.pdf · 5 字节 · 已上传/)).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: '执行工具' }));
  await screen.findByText(/9007199254740993.123456789/);
  expect(vi.mocked(api.submit).mock.calls[0]?.[1].fileCode).toBe('owned-input');
});

it('requires an authorized target and submits only its selected execution profile with explicit extraction configuration', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, targetKinds: ['AI'], requiresOutputSchema: true });
  vi.mocked(api.targets).mockResolvedValue({ items: [{ kind: 'AI', targetId: 'target-1', label: '授权模型模板', executionSource: '{"executionProfile":{"code":"extract","version":"4"},"variablesSchema":{"type":"object"}}' }], pageNo: 1, pageSize: 20, total: '1' });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeDisabled());
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'AI 授权目标' }));
  await userEvent.click(await screen.findByText('授权模型模板'));
  expect(screen.getByLabelText('模板变量编辑方式')).toBeInTheDocument();
  await waitFor(() => expect(execute).toBeEnabled()); await userEvent.click(execute);
  await screen.findByText(/9007199254740993.123456789/);
  expect(vi.mocked(api.submit).mock.calls[0]?.[1].executionSource).toBe('{"executionProfile":{"code":"extract","version":"4"},"outputSchema":{"type":"object","properties":{}},"variables":{}}');
});

it('polls an accepted waiting run and reads output only when the server marks it available', async () => {
  const api = transport(); vi.mocked(api.submit).mockResolvedValue({ ...run, state: 'WAITING_RESOURCE', resultAvailable: false });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute); expect(await screen.findByText('等待资源')).toBeInTheDocument();
  expect(api.output).not.toHaveBeenCalled();
  expect(await screen.findByText(/9007199254740993.123456789/, {}, { timeout: 4000 })).toBeInTheDocument();
});

it('continues status polling after a transient read failure without resubmitting the command', async () => {
  const api = transport(); vi.mocked(api.submit).mockResolvedValue({ ...run, state: 'PENDING', resultAvailable: false });
  vi.mocked(api.run).mockRejectedValueOnce(new ApiError('network', '状态读取中断'));
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText(/9007199254740993.123456789/, {}, { timeout: 4500 })).toBeInTheDocument();
  expect(api.submit).toHaveBeenCalledTimes(1);
});

it('identifies each invalid root in form order before creating a debug session', async () => {
  const api = transport();
  renderWithDesign(subject(api));
  const run = await screen.findByRole('button', { name: '执行工具' });
  await waitFor(() => expect(run).toBeEnabled());
  for (const group of ['测试输入', '工具参数']) {
    await userEvent.click(within(screen.getByRole('region', { name: group })).getByText('JSON 源码'));
    fireEvent.change(screen.getByLabelText(group + ' JSON 源码'), { target: { value: '[]' } });
  }
  for (const group of ['测试输入', '工具参数']) {
    await userEvent.click(run);
    expect(await screen.findByText(group + '必须是 JSON 对象')).toBeVisible();
    expect(screen.getByRole('group', { name: '工具调试反馈' })).toHaveFocus();
    fireEvent.change(screen.getByLabelText(group + ' JSON 源码'), { target: { value: '{}' } });
    expect(screen.queryByRole('group', { name: '工具调试反馈' })).not.toBeInTheDocument();
  }
  expect(api.createSession).not.toHaveBeenCalled();
  expect(api.submit).not.toHaveBeenCalled();
  expect(run).toBeEnabled();
  await userEvent.click(run);
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(1));
});

it('uses the selected descriptor NUMBER type with a compatible registered expression provider', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, inputKind: 'EXPRESSION' });
  vi.mocked(api.expressionProviders).mockResolvedValue([{ coordinates: { providerCode: 'numeric', providerContractVersion: '3', dialectVersion: '2' }, securityProfileVersion: '1', engineArtifactVersion: '4', authoringProfile: {}, capabilities: { supportedResultTypes: ['NUMBER'], deterministic: true, functions: [], implementation: {} } }]);
  const numericTool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, outputSchema: { type: 'object', properties: { value: { type: 'number' } } } } };
  renderWithDesign(subject(api, { tool: numericTool }));
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: '表达式提供者' }));
  await userEvent.click(await screen.findByText('numeric · 3 · 2'));
  fireEvent.change(screen.getByRole('textbox', { name: '表达式源码' }), { target: { value: 'amount + 1' } });
  const execute = screen.getByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute); await screen.findByText(/9007199254740993.123456789/);
  expect(vi.mocked(api.submit).mock.calls[0]?.[1].executionSource).toBe('{"definition":{"providerCode":"numeric","providerContractVersion":"3","dialectVersion":"2","source":"amount + 1"},"resultType":"NUMBER","inputSchema":{"type":"object","properties":{}}}');
});

it('queries the read endpoint when idempotent acceptance returns a terminal run without readable results', async () => {
  const api = transport(); vi.mocked(api.submit).mockResolvedValue({ ...run, resultAvailable: false });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText(/9007199254740993.123456789/)).toBeInTheDocument();
  expect(api.run).toHaveBeenCalledWith('9007199254740993', expect.any(AbortSignal));
});


it('refuses catalog implementation drift and mismatched session owners before a command is sent', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValueOnce({ ...capability, implementationDigest: 'changed-digest' });
  const view = renderWithDesign(subject(api));
  expect(await screen.findByText('工具实现摘要已变化，请刷新目录后重新打开')).toBeInTheDocument();
  expect(api.createSession).not.toHaveBeenCalled();
  view.unmount();
  vi.mocked(api.createSession).mockResolvedValue({ sessionId: '2', toolCode: 'other.tool', toolVersion: '1', implementationDigest: authoringTool.descriptor.implementationDigest, expiresAt: '2099-01-01T00:00:00Z', upload: { filePurpose: 'TOOL_DEBUG', bizType: 'TOOL_DEBUG_SESSION', bizId: '2', bizRole: 'INPUT' } });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText('调试会话与固定工具不匹配，请重新打开')).toBeInTheDocument();
  expect(api.submit).not.toHaveBeenCalled();
});

it('submits layout output structure without introducing AI template variables', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, targetKinds: ['OCR'], requiresOutputSchema: true });
  vi.mocked(api.targets).mockResolvedValue({ items: [{ kind: 'OCR', targetId: 'layout-1', label: '授权版面目标', executionSource: '{"executionProfile":{"code":"layout","version":"2"}}' }], pageNo: 1, pageSize: 20, total: '1' });
  renderWithDesign(subject(api));
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'OCR 授权目标' }));
  await userEvent.click(await screen.findByText('授权版面目标'));
  const execute = screen.getByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute); await screen.findByText(/9007199254740993.123456789/);
  expect(vi.mocked(api.submit).mock.calls[0]?.[1].executionSource).toBe('{"executionProfile":{"code":"layout","version":"2"},"outputSchema":{"type":"object","properties":{}}}');
});

it('explicitly reuses a readable historical artifact in a new session and clears an uploaded source', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, inputKind: 'FILE', contentTypes: ['application/pdf'], maximumInputBytes: '100' });
  vi.mocked(api.upload).mockResolvedValue({ fileCode: 'old-upload', originalFilename: 'upload.pdf', contentType: 'application/pdf', sizeBytes: '5', checksumSha256: 'a'.repeat(64), status: 'AVAILABLE' });
  vi.mocked(api.run).mockResolvedValue({ ...run, runId: '81', sessionId: '90', artifacts: [{ artifactId: '9007199254740995', role: 'PREPROCESS_PAGE', filename: 'history.pdf', contentType: 'application/pdf', sizeBytes: '99', checksumSha256: 'b'.repeat(64) }] });
  const view = renderWithDesign(subject(api));
  await screen.findByRole('button', { name: '选择并上传文件' });
  fireEvent.change(document.querySelector('input[type=file]')!, { target: { files: [new File(['input'], 'upload.pdf', { type: 'application/pdf' })] } });
  await screen.findByText(/upload.pdf · 5 字节 · 已上传/);
  fireEvent.change(screen.getByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  await userEvent.click(await screen.findByRole('button', { name: '用作本次输入 history.pdf' }));
  expect(await screen.findByText(/来源产物：history.pdf/)).toBeInTheDocument();
  expect(screen.queryByText(/upload.pdf · 5 字节 · 已上传/)).not.toBeInTheDocument();
  expect(api.createSession).toHaveBeenCalledTimes(1); expect(api.submit).not.toHaveBeenCalled();
  view.rerender(subject(api, { canRead: false }));
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
  view.rerender(subject(api));
  const owner = await vi.mocked(api.createSession).mock.results[0]?.value;
  vi.mocked(api.createSession).mockResolvedValue({ ...owner!, sessionId: '4', upload: { ...owner!.upload, bizId: '4' } });
  vi.mocked(api.submit).mockResolvedValue({ ...run, sessionId: '4' });
  await userEvent.click(screen.getByRole('button', { name: '执行工具' }));
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(1));
  expect(api.createSession).toHaveBeenCalledTimes(2);
  expect(vi.mocked(api.submit).mock.calls[0]?.slice(0, 2)).toEqual(['4', expect.objectContaining({ fileCode: null, inputArtifactId: '9007199254740995' })]);
  const previousKey = vi.mocked(api.submit).mock.calls[0]?.[1].idempotencyKey;
  vi.mocked(api.upload).mockResolvedValue({ fileCode: 'replacement-upload', originalFilename: 'replacement.pdf', contentType: 'application/pdf', sizeBytes: '6', checksumSha256: 'c'.repeat(64), status: 'AVAILABLE' });
  fireEvent.change(document.querySelector('input[type=file]')!, { target: { files: [new File(['second'], 'replacement.pdf', { type: 'application/pdf' })] } });
  await screen.findByText(/replacement.pdf · 6 字节 · 已上传/);
  expect(screen.queryByText(/来源产物：history.pdf/)).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: '执行工具' }));
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(2));
  expect(vi.mocked(api.submit).mock.calls[1]?.[1]).toMatchObject({ fileCode: 'replacement-upload', inputArtifactId: null });
  expect(vi.mocked(api.submit).mock.calls[1]?.[1].idempotencyKey).not.toBe(previousKey);
});

it('does not offer artifact reuse for an incompatible MIME or oversized artifact', async () => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, inputKind: 'FILE', contentTypes: ['application/pdf'], maximumInputBytes: '10' });
  vi.mocked(api.run).mockResolvedValue({ ...run, runId: '81', artifacts: [{ artifactId: '11', role: 'INPUT', filename: 'wrong.png', contentType: 'image/png', sizeBytes: '1', checksumSha256: 'a'.repeat(64) }, { artifactId: '12', role: 'INPUT', filename: 'large.pdf', contentType: 'application/pdf', sizeBytes: '11', checksumSha256: 'a'.repeat(64) }] });
  renderWithDesign(subject(api));
  fireEvent.change(await screen.findByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  await screen.findByText(/large.pdf · 11 字节/);
  expect(screen.queryByRole('button', { name: /用作本次输入/ })).not.toBeInTheDocument();
});

it.each(['TOOL_DEBUG_VERSION_NOT_ADAPTED', 'TOOL_DEBUG_OCR_TARGET_UNAVAILABLE'])('reads historical results independently of current execution availability: %s', async unavailableReason => {
  const api = transport(); vi.mocked(api.capabilities).mockResolvedValue({ ...capability, supported: false, unavailableReason });
  vi.mocked(api.run).mockResolvedValue({ ...run, runId: '81' });
  renderWithDesign(subject(api, { canExecute: false }));
  expect(await screen.findByText(unavailableReason)).toBeInTheDocument();
  fireEvent.change(screen.getByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  expect(await screen.findByLabelText('历史运行 JSON 输出')).toHaveTextContent('9007199254740993.123456789');
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '刷新历史运行' })).toBeEnabled();
  expect(api.createSession).not.toHaveBeenCalled(); expect(api.submit).not.toHaveBeenCalled();
});

it('uses a PNG from a different tool historical run without mixing it with the current tool result', async () => {
  const api = transport(); const currentTool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, code: 'image.normalize', version: '1' } };
  vi.mocked(api.capabilities).mockResolvedValue({ ...capability, toolCode: 'image.normalize', toolVersion: '1', inputKind: 'FILE', contentTypes: ['image/png'], maximumInputBytes: '100' });
  vi.mocked(api.run).mockResolvedValue({ ...run, runId: '81', sessionId: '90', toolCode: 'pdf.render', toolVersion: '2', artifacts: [{ artifactId: '11', role: 'PREPROCESS_PAGE', filename: 'rendered.png', contentType: 'image/png', sizeBytes: '99', checksumSha256: 'b'.repeat(64) }] });
  const originalOwner = await api.createSession({ toolCode: 'image.normalize', toolVersion: '1', implementationDigest: currentTool.descriptor.implementationDigest });
  vi.mocked(api.createSession).mockClear().mockResolvedValue({ ...originalOwner, toolCode: 'image.normalize', toolVersion: '1' });
  vi.mocked(api.submit).mockResolvedValue({ ...run, toolCode: 'image.normalize', toolVersion: '1' });
  renderWithDesign(subject(api, { tool: currentTool }));
  fireEvent.change(await screen.findByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  expect(await screen.findByText('历史来源工具：pdf.render@2')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: '用作本次输入 rendered.png' }));
  expect(await screen.findByText(/^来源工具：pdf.render@2/)).toBeInTheDocument();
  expect(api.createSession).not.toHaveBeenCalled(); expect(api.submit).not.toHaveBeenCalled();
  await userEvent.click(screen.getByRole('button', { name: '执行工具' }));
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(1));
  expect(api.createSession).toHaveBeenCalledWith({ toolCode: 'image.normalize', toolVersion: '1', implementationDigest: currentTool.descriptor.implementationDigest }, expect.any(AbortSignal));
  expect(vi.mocked(api.submit).mock.calls[0]?.[1]).toMatchObject({ fileCode: null, inputArtifactId: '11' });
  expect(await screen.findByText('当前运行工具：image.normalize@1')).toBeInTheDocument();
  expect(screen.getByText('历史来源工具：pdf.render@2')).toBeInTheDocument();
});

it('keeps a late historical output and failure from replacing a newer source view', async () => {
  const api = transport();
  let finishOutput!: (value: ReturnType<typeof parseJsonSource>) => void;
  let rejectOld!: (reason: Error) => void;
  vi.mocked(api.run).mockImplementation(id => id === '80' ? new Promise<ToolDebugRun>((_, reject) => { rejectOld = reject; }) : Promise.resolve({ ...run, runId: id, toolCode: id === '81' ? 'pdf.render' : 'image.normalize', toolVersion: '2' }));
  vi.mocked(api.output).mockImplementation(id => id === '81' ? new Promise(resolve => { finishOutput = resolve; }) : Promise.resolve(parseJsonSource('{"source":"newest-history"}')));
  renderWithDesign(subject(api));
  const input = await screen.findByRole('textbox', { name: '继续查看运行编号' });
  const lookup = async (id: string) => { fireEvent.change(input, { target: { value: id } }); await userEvent.click(screen.getByRole('button', { name: '继续查看运行' })); };
  await lookup('81'); await waitFor(() => expect(api.output).toHaveBeenCalledWith('81', expect.any(AbortSignal)));
  await lookup('80'); await lookup('82');
  expect(await screen.findByLabelText('历史运行 JSON 输出')).toHaveTextContent('newest-history');
  await act(async () => { finishOutput(parseJsonSource('{"source":"stale-history"}')); rejectOld(new Error('旧历史读取错误')); });
  expect(screen.getByLabelText('历史运行 JSON 输出')).toHaveTextContent('newest-history');
  expect(screen.queryByText(/stale-history|旧历史读取错误/)).not.toBeInTheDocument();
  expect(screen.getByText('历史来源工具：image.normalize@2')).toBeInTheDocument();
});

it('still refuses a different tool returned when polling the current execution run', async () => {
  const api = transport(); vi.mocked(api.submit).mockResolvedValue({ ...run, state: 'PENDING', resultAvailable: false });
  vi.mocked(api.run).mockResolvedValue({ ...run, toolCode: 'other.tool' });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText('运行不属于当前精确工具', {}, { timeout: 3500 })).toBeInTheDocument();
  expect(api.output).not.toHaveBeenCalled();
});

it('invalidates a historical read on a trusted identity change', async () => {
  const api = transport(); let finish!: (value: ToolDebugRun) => void;
  vi.mocked(api.run).mockImplementationOnce(() => new Promise<ToolDebugRun>(resolve => { finish = resolve; }));
  const view = renderWithDesign(subject(api));
  fireEvent.change(await screen.findByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  view.rerender(subject(api, { identity: 'session-b' }));
  await act(async () => { finish({ ...run, runId: '81', toolCode: 'old-source', toolVersion: '2' }); });
  expect(screen.queryByText('历史来源工具：old-source@2')).not.toBeInTheDocument();
  expect(screen.getByRole('textbox', { name: '继续查看运行编号' })).toHaveValue('');
  expect(api.output).not.toHaveBeenCalled();
});


it('rejects the same tool code at a different version while polling the current run', async () => {
  const api = transport(); vi.mocked(api.submit).mockResolvedValue({ ...run, state: 'PENDING', resultAvailable: false });
  vi.mocked(api.run).mockResolvedValue({ ...run, toolVersion: '2' });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText('运行不属于当前精确工具', {}, { timeout: 3500 })).toBeInTheDocument();
  expect(api.output).not.toHaveBeenCalled();
});

it.each(['version', 'digest'] as const)('ignores late capability/output/history responses after an exact %s switch', async coordinate => {
  const api = transport();
  let finishCapability!: (value: ToolDebugCapability) => void;
  let finishOutput!: (value: ReturnType<typeof parseJsonSource>) => void;
  let finishHistory!: (value: ToolDebugRun) => void;
  vi.mocked(api.output).mockImplementationOnce(() => new Promise<ReturnType<typeof parseJsonSource>>(resolve => { finishOutput = resolve; }));
  vi.mocked(api.run).mockImplementationOnce(() => new Promise<ToolDebugRun>(resolve => { finishHistory = resolve; }));
  const view = renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' }); await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute); await waitFor(() => expect(api.output).toHaveBeenCalledTimes(1));
  fireEvent.change(screen.getByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  const nextTool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, ...(coordinate === 'version' ? { version: '2' } : { implementationDigest: 'new-digest' }) } };
  vi.mocked(api.capabilities).mockImplementationOnce(() => new Promise<ToolDebugCapability>(resolve => { finishCapability = resolve; }));
  view.rerender(subject(api, { tool: nextTool }));
  await waitFor(() => expect(api.capabilities).toHaveBeenCalledTimes(2));
  const lastTool = { ...nextTool, descriptor: { ...nextTool.descriptor, implementationDigest: 'final-digest' } };
  vi.mocked(api.capabilities).mockResolvedValue({ ...capability, toolVersion: lastTool.descriptor.version, implementationDigest: 'final-digest', supported: false, unavailableReason: '最新工具不可执行' });
  view.rerender(subject(api, { tool: lastTool }));
  await screen.findByText('最新工具不可执行');
  await act(async () => {
    finishCapability({ ...capability, toolVersion: nextTool.descriptor.version, implementationDigest: nextTool.descriptor.implementationDigest });
    finishOutput(parseJsonSource('{"source":"stale-output"}'));
    finishHistory({ ...run, runId: '81', toolVersion: '2' });
  });
  expect(screen.getByText('最新工具不可执行')).toBeInTheDocument();
  expect(screen.queryByText(/stale-output/)).not.toBeInTheDocument();
  expect(screen.queryByText('历史来源工具：fixture.read@2')).not.toBeInTheDocument();
  expect(screen.getByRole('textbox', { name: '继续查看运行编号' })).toHaveValue('');
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
});

it.each(['missing', 'unsupported'] as const)('reads historical v2 with truthful identity when its precise executable version is %s', async availability => {
  const api = transport();
  const historicalTool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, code: 'pdf.render', version: '2' } };
  if (availability === 'missing') vi.mocked(api.capabilities).mockRejectedValue(new ApiError('validation', '精确工具版本不存在', 404, 'TOOL_VERSION_NOT_FOUND'));
  else vi.mocked(api.capabilities).mockResolvedValue({ ...capability, toolCode: 'pdf.render', toolVersion: '2', supported: false, unavailableReason: '此版本当前不可执行' });
  vi.mocked(api.run).mockResolvedValue({ ...run, runId: '81', toolCode: 'pdf.render', toolVersion: '2' });
  renderWithDesign(subject(api, { tool: historicalTool }));
  await screen.findByText(availability === 'missing' ? '精确工具版本不存在' : '此版本当前不可执行');
  fireEvent.change(screen.getByRole('textbox', { name: '继续查看运行编号' }), { target: { value: '81' } });
  await userEvent.click(screen.getByRole('button', { name: '继续查看运行' }));
  expect(await screen.findByLabelText('历史运行 JSON 输出')).toHaveTextContent('9007199254740993.123456789');
  expect(screen.getByText('历史来源工具：pdf.render@2')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
  expect(api.createSession).not.toHaveBeenCalled(); expect(api.submit).not.toHaveBeenCalled();
});


it('submits current expression.eval@1 only as the BOOLEAN declared by the tool', async () => {
  const api = transport();
  const expressionTool = { ...authoringTool, descriptor: { ...authoringTool.descriptor, code: 'expression.eval', outputSchema: { type: 'object', properties: { value: { type: 'boolean' } } } } };
  vi.mocked(api.capabilities).mockResolvedValue({ ...capability, toolCode: 'expression.eval', inputKind: 'EXPRESSION' });
  const owner = await api.createSession({ toolCode: 'expression.eval', toolVersion: '1', implementationDigest: expressionTool.descriptor.implementationDigest });
  vi.mocked(api.createSession).mockClear().mockResolvedValue({ ...owner, toolCode: 'expression.eval' });
  vi.mocked(api.submit).mockResolvedValue({ ...run, toolCode: 'expression.eval' });
  vi.mocked(api.expressionProviders).mockResolvedValue([
    { coordinates: { providerCode: 'numeric-only', providerContractVersion: '1', dialectVersion: '2' }, securityProfileVersion: '1', engineArtifactVersion: '1', authoringProfile: {}, capabilities: { supportedResultTypes: ['NUMBER'], deterministic: true, functions: [], implementation: {} } },
    { coordinates: { providerCode: 'shared', providerContractVersion: '1', dialectVersion: '2' }, securityProfileVersion: '1', engineArtifactVersion: '1', authoringProfile: {}, capabilities: { supportedResultTypes: ['BOOLEAN', 'NUMBER'], deterministic: true, functions: [], implementation: {} } }
  ]);
  renderWithDesign(subject(api, { tool: expressionTool }));
  const execute = await screen.findByRole('button', { name: '执行工具' });
  await waitFor(() => expect(execute).toBeDisabled());
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: '表达式提供者' }));
  await screen.findByText('shared · 1 · 2');
  expect(screen.queryByText('numeric-only · 1 · 2')).not.toBeInTheDocument();
  await userEvent.click(screen.getByText('shared · 1 · 2'));
  fireEvent.change(screen.getByRole('textbox', { name: '表达式源码' }), { target: { value: 'amount > 0' } });
  await waitFor(() => expect(execute).toBeEnabled()); await userEvent.click(execute);
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(1));
  expect(api.createSession).toHaveBeenCalledWith({ toolCode: 'expression.eval', toolVersion: '1', implementationDigest: expressionTool.descriptor.implementationDigest }, expect.any(AbortSignal));
  expect(vi.mocked(api.submit).mock.calls[0]?.[1].executionSource).toContain('"resultType":"BOOLEAN"');
});

it('allows editing and a fresh attempt if creating the session failed before submission',async () => {
  const api = transport();
  vi.mocked(api.createSession).mockRejectedValueOnce(new Error('会话未创建'));
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' });
  await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText('会话未创建')).toBeVisible();
  expect(api.submit).not.toHaveBeenCalled();
  expect(screen.queryByRole('button', { name: '查回本次运行' })).not.toBeInTheDocument();
  await userEvent.click(execute);
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(1));
  expect(api.createSession).toHaveBeenCalledTimes(2);
});

it('clears an expired session without freezing an unaccepted tool run',async () => {
  const api = transport();
  vi.mocked(api.submit).mockRejectedValueOnce(new ApiError('server','调试状态已变化',409,'TOOL_DEBUG_SESSION_EXPIRED'));
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' });
  await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByText('调试会话已过期，请重新执行')).toBeVisible();
  expect(screen.queryByRole('button', { name: '查回本次运行' })).not.toBeInTheDocument();
  await userEvent.click(execute);
  await waitFor(() => expect(api.submit).toHaveBeenCalledTimes(2));
  expect(api.createSession).toHaveBeenCalledTimes(2);
  const [first,second] = vi.mocked(api.submit).mock.calls;
  expect(second[1].idempotencyKey).not.toBe(first[1].idempotencyKey);
});

it('shows the terminal error returned by a recovered run without resubmitting',async () => {
  const api = transport();
  vi.mocked(api.submit).mockRejectedValueOnce(new TypeError('回执丢失'))
    .mockResolvedValueOnce({ ...run, state:'FAILED', resultAvailable:false });
  vi.mocked(api.run).mockResolvedValueOnce({ ...run, state:'FAILED', resultAvailable:false, errorCode:'INPUT_INVALID',errorMessage:'页码超出文件范围' });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' });
  await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  await userEvent.click(await screen.findByRole('button', { name: '查回本次运行' }));
  expect(await screen.findByText('页码超出文件范围')).toBeVisible();
  expect(api.submit).toHaveBeenCalledTimes(2);
  expect(api.run).toHaveBeenCalledTimes(1);
  expect(api.output).not.toHaveBeenCalled();
});

it('removes the old JSON when a refresh reports the result is no longer available', async () => {
  const api = transport();
  vi.mocked(api.run).mockResolvedValueOnce({ ...run, resultAvailable: false });
  renderWithDesign(subject(api));
  const execute = await screen.findByRole('button', { name: '执行工具' });
  await waitFor(() => expect(execute).toBeEnabled());
  await userEvent.click(execute);
  expect(await screen.findByLabelText('工具 JSON 输出')).toBeVisible();
  await userEvent.click(screen.getByRole('button', { name: '刷新运行状态' }));
  expect(await screen.findByText(/结果当前不可读取/)).toBeVisible();
  expect(screen.queryByLabelText('工具 JSON 输出')).not.toBeInTheDocument();
});
