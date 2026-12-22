import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { authoringTool } from '../tool-flow/fileParseToolFlowAuthoringFixtures';
import * as api from '../../../shared/api/fileParsingToolFlowApi';
import { fileParsingToolDebugApi } from '../../../shared/api/fileParsingToolDebugApi';
import { ApiError } from '../../../shared/api/httpClient';
import { parseJsonSchemaSource } from '../../../shared/utils/jsonSchemaSource';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { PlatformConsoleAuthProvider } from '../../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../../types';
import { FileParseToolCatalog } from './FileParseToolCatalog';

const tool: api.FileParseToolOption = { ...authoringTool, requiresTargetBinding: true, descriptor: {
  ...authoringTool.descriptor, code: 'pdf.render', allowedStages: ['PREPROCESS'], portGrants: ['PREPROCESS', 'ARTIFACT_WRITE'], effectClass: 'LOCAL_ARTIFACT', replayContract: 'NATIVE_FACT_VERIFY',
  parameterSchema: parseJsonSchemaSource(parseJsonSource('{"type":"object","required":["limit"],"properties":{"limit":{"type":"number","minimum":9007199254740993.123456789}}}'))
} };
const auth: PlatformConsoleAuthState = { me: null, sessionVersion: '1', availableTenants: [], permissionsSet: new Set(), rolesSet: new Set(), logout: () => {}, isInitializing: false, isSwitchingTenant: false, isAuthenticated: true, loadAvailableTenants: async () => [], switchTenant: async () => {}, refreshMe: async () => null };
function subject(identity: string) { return <PlatformConsoleAuthProvider auth={auth}><ConfigProvider locale={zhCN}><FileParseToolCatalog identity={identity} /></ConfigProvider></PlatformConsoleAuthProvider>; }
const page = { items: [tool], total: 21, pageNo: 1, pageSize: 20, totalPages: 2, hasNext: true };
beforeEach(() => { vi.spyOn(api, 'listFileParseTools').mockResolvedValue(page); });
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('shows registered purposes and exact parameter constraints in a closable detail drawer', async () => {
  renderWithDesign(subject("session-a"));
  expect(await screen.findByText('PDF 页面渲染')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: '查看 pdf.render@1' }));
  const drawer = await screen.findByRole('dialog', { name: '工具详情：pdf.render@1' });
  expect(within(drawer).getByText('9007199254740993.123456789', { exact: false })).toBeInTheDocument();
  expect(within(drawer).getByText('需要绑定原生执行目标')).toBeInTheDocument();
  await userEvent.click(within(drawer).getAllByRole('button', { name: /^关\s*闭$/ }).at(-1)!);
  await waitFor(() => expect(drawer).not.toBeVisible());
});

it('pages on the server and resets to the first page when stage and dependency filters change', async () => {
  renderWithDesign(subject("session-a"));
  await screen.findByText('PDF 页面渲染');
  await userEvent.click(screen.getByTitle('下一页'));
  await waitFor(() => expect(api.listFileParseTools).toHaveBeenLastCalledWith(undefined, 2, expect.any(AbortSignal), undefined, 20));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '适用阶段' }));
  await userEvent.click((await screen.findAllByText('抽取')).at(-1)!);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '所需依赖' }));
  await userEvent.click((await screen.findAllByText('OCR 引擎')).at(-1)!);
  await userEvent.click(screen.getByRole('button', { name: '查询' }));
  await waitFor(() => expect(api.listFileParseTools).toHaveBeenLastCalledWith('EXTRACT', 1, expect.any(AbortSignal), 'OCR', 20));
  await userEvent.click(screen.getByRole('button', { name: '重置' }));
  await waitFor(() => expect(api.listFileParseTools).toHaveBeenLastCalledWith(undefined, 1, expect.any(AbortSignal), undefined, 20));
});

it('keeps a failed catalog visible as an error and retries without pretending it is empty', async () => {
  vi.mocked(api.listFileParseTools).mockRejectedValueOnce(new ApiError('permission', '目录无访问权限', 403, 'FORBIDDEN'));
  renderWithDesign(subject("session-a"));
  expect(await screen.findByText('目录无访问权限，请检查文件解析配置读取权限')).toBeInTheDocument();
  expect(screen.queryByText('暂无已注册工具')).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: /^重\s*试$/ }));
  expect(await screen.findByText('PDF 页面渲染')).toBeInTheDocument();
});

it('drops a late old-session response and clears a detail when refreshing the directory', async () => {
  let finish!: (value: typeof page) => void;
  vi.mocked(api.listFileParseTools).mockImplementationOnce(() => new Promise<typeof page>(resolve => { finish = resolve; }));
  const view = renderWithDesign(subject("session-a"));
  view.rerender(subject("session-b"));
  await screen.findByText('PDF 页面渲染');
  await act(async () => { finish({ ...page, items: [{ ...tool, descriptor: { ...tool.descriptor, code: 'old.tool' } }] }); });
  expect(screen.queryByText('old.tool')).not.toBeInTheDocument();
  const refresh = screen.getByRole('button', { name: '刷新目录' });
  await userEvent.click(screen.getByRole('button', { name: '查看 pdf.render@1' }));
  fireEvent.click(refresh);
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
});

it('shows unknown tools unchanged and distinguishes an empty directory', async () => {
  vi.mocked(api.listFileParseTools).mockResolvedValueOnce({ ...page, items: [authoringTool] });
  renderWithDesign(subject("session-a"));
  expect(await screen.findByText('fixture.read')).toBeInTheDocument();
  expect(screen.getByText('此工具版本尚未提供中文用途说明')).toBeInTheDocument();
  vi.mocked(api.listFileParseTools).mockResolvedValueOnce({ ...page, items: [], total: 0 });
  await userEvent.click(screen.getByRole('button', { name: '刷新目录' }));
  expect(await screen.findByText('暂无已注册工具')).toBeInTheDocument();
});

it('does not reopen the preceding session detail when a new session catalog arrives', async () => {
  const view = renderWithDesign(subject('session-a'));
  await userEvent.click(await screen.findByRole('button', { name: '查看 pdf.render@1' }));
  expect(await screen.findByRole('dialog')).toBeVisible();
  let finish!: (value: typeof page) => void;
  vi.mocked(api.listFileParseTools).mockImplementationOnce(() => new Promise<typeof page>(resolve => { finish = resolve; }));
  view.rerender(subject('session-b'));
  await waitFor(() => expect(api.listFileParseTools).toHaveBeenCalledTimes(2));
  await act(async () => { finish(page); });
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

it('ignores a rejected old-session request after the new catalog has loaded', async () => {
  let reject!: (error: Error) => void;
  vi.mocked(api.listFileParseTools).mockImplementationOnce(() => new Promise<typeof page>((_, fail) => { reject = fail; }));
  const view = renderWithDesign(subject('session-a'));
  view.rerender(subject('session-b'));
  await screen.findByText('PDF 页面渲染');
  await act(async () => { reject(new Error('旧会话加载失败')); });
  expect(screen.queryByText('旧会话加载失败')).not.toBeInTheDocument();
  expect(screen.getByText('PDF 页面渲染')).toBeInTheDocument();
});

it('collapses nested field explanations and formats the original JSON without rounding values', async () => {
  const nestedTool: api.FileParseToolOption = { ...tool, descriptor: { ...tool.descriptor,
    parameterSchema: parseJsonSchemaSource(parseJsonSource('{"type":"object","properties":{"options":{"type":"object","properties":{"threshold":{"type":"number","minimum":9007199254740993.123456789}}}}}'))
  } };
  vi.mocked(api.listFileParseTools).mockResolvedValueOnce({ ...page, items: [nestedTool] });
  renderWithDesign(subject('session-a'));
  await userEvent.click(await screen.findByRole('button', { name: '查看 pdf.render@1' }));
  const dialog = within(await screen.findByRole('dialog'));
  const threshold = dialog.getByText('threshold', { exact: true });
  expect(threshold).toBeVisible();
  await userEvent.click(dialog.getByRole('button', { name: '收起 options 字段' }));
  expect(threshold).not.toBeVisible();
  await userEvent.click(dialog.getByRole('button', { name: '展开 options 字段' }));
  expect(dialog.getByText('threshold', { exact: true })).toBeVisible();
  await userEvent.click(dialog.getByText('原始参数 Schema'));
  const pre = dialog.getByText((_, element) => element?.tagName === 'PRE');
  expect(pre.textContent).toContain('\n  "type": "object",\n');
  expect(pre.textContent).toContain('"minimum": 9007199254740993.123456789');
});

it('offers a version-fixed list debug entry without implying execute permission', async () => {
  vi.spyOn(fileParsingToolDebugApi, 'capabilities').mockResolvedValue({ toolCode: 'pdf.render', toolVersion: '1', implementationDigest: tool.descriptor.implementationDigest, supported: true, unavailableReason: null, inputKind: 'FILE', contentTypes: [], maximumInputBytes: '1024', inputSchema: {}, parameterSchema: {}, requiresOutputSchema: false, targetKinds: [] });
  renderWithDesign(subject('session-a'));
  await userEvent.click(await screen.findByRole('button', { name: '调试 pdf.render@1' }));
  expect(await screen.findByRole('dialog', { name: '在线调试：pdf.render@1' })).toBeVisible();
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
});


it('opens the same exact version from the detail debug action', async () => {
  vi.spyOn(fileParsingToolDebugApi, 'capabilities').mockResolvedValue({ toolCode: 'pdf.render', toolVersion: '1', implementationDigest: tool.descriptor.implementationDigest, supported: true, unavailableReason: null, inputKind: 'FILE', contentTypes: [], maximumInputBytes: '1024', inputSchema: {}, parameterSchema: {}, requiresOutputSchema: false, targetKinds: [] });
  renderWithDesign(subject('session-a'));
  await userEvent.click(await screen.findByRole('button', { name: '查看 pdf.render@1' }));
  await userEvent.click(screen.getByRole('button', { name: '在线调试此版本' }));
  expect(await screen.findByRole('dialog', { name: '在线调试：pdf.render@1' })).toBeVisible();
  expect(await screen.findByRole('button', { name: '选择并上传文件' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '执行工具' })).toBeDisabled();
});
