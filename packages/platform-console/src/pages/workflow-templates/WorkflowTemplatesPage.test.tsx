vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkflowTemplatesPage } from './WorkflowTemplatesPage';
import {
  buildWorkflowTemplateExportPayload,
  serializeWorkflowTemplateExportPayload
} from '../../features/workflow-designer/workflowTemplateImportExport';
import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import { ApiError } from '../../shared/api/httpClient';

const workflowTemplateApiMock = vi.hoisted(() => ({
  archiveWorkflowTemplate: vi.fn(),
  createWorkflowTemplateDraft: vi.fn(),
  getWorkflowTemplate: vi.fn(),
  listWorkflowTemplates: vi.fn(),
  publishWorkflowTemplate: vi.fn()
}));

const deniedPermissions = vi.hoisted(() => new Set<string>());

vi.mock('../../shared/api/workflowTemplateApi', async () => ({ ...await vi.importActual<typeof import('../../shared/api/workflowTemplateApi')>('../../shared/api/workflowTemplateApi'), ...workflowTemplateApiMock }));
vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: (permissions: string[]) => permissions.some((permission) => !deniedPermissions.has(permission))
}));
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children, permissions }: { children: ReactNode; permissions: string[] }) => permissions.some((permission) => !deniedPermissions.has(permission)) ? <>{children}</> : null
}));

describe('WorkflowTemplatesPage', () => {
  beforeEach(() => {
    deniedPermissions.clear();
    workflowTemplateApiMock.listWorkflowTemplates.mockResolvedValue(templatePage());
    workflowTemplateApiMock.publishWorkflowTemplate.mockResolvedValue(template());
    workflowTemplateApiMock.archiveWorkflowTemplate.mockResolvedValue(template({ latestStatus: 'ARCHIVED' }));
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ version: 2, status: 'PUBLISHED' }));
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockResolvedValue(templateDetail({ version: 3, status: 'DRAFT' }));
    Object.defineProperty(URL, 'createObjectURL', {
      value: vi.fn(() => 'blob:workflow-template'),
      configurable: true
    });
    Object.defineProperty(URL, 'revokeObjectURL', {
      value: vi.fn(),
      configurable: true
    });
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('renders graph workflow template list without mode selection', async () => {
    renderWithAntdApp(
      <MemoryRouter>
        <WorkflowTemplatesPage />
      </MemoryRouter>
    );

    expect(await screen.findByText('工作流模板')).toBeInTheDocument();
    expect(await screen.findByText('agent-onboarding')).toBeInTheDocument();
    expect(screen.getByText('代理入驻')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /编辑草稿/ })).toHaveAttribute(
      'href',
      '/platform/workflow-templates/agent-onboarding/versions/2/designer?metadataScope=APP'
    );

    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
  });

  it('prioritizes the template name and keeps secondary actions in an accessible menu', async () => {
    renderWithAntdApp(<MemoryRouter><WorkflowTemplatesPage /></MemoryRouter>);

    const row = await screen.findByRole('row', { name: /代理入驻/ });
    expect(within(row).getByText('代理入驻').closest('strong')).not.toBeNull();
    expect(within(row).getByRole('button', { name: '复制模板编码' })).toBeInTheDocument();
    expect(within(row).getByText('最新草稿 v2')).toBeInTheDocument();
    expect(within(row).getByText('已发布 v1')).toBeInTheDocument();
    expect(within(row).queryByRole('button', { name: /复制草稿|发布|归档|导出/ })).not.toBeInTheDocument();
    expect(within(row).getByRole('button', { name: /更多操作/ })).toBeInTheDocument();
  });

  it('allows a publisher to view the template without exposing editing actions', async () => {
    deniedPermissions.add('workflow:template:edit');
    const user = userEvent.setup();
    renderWithAntdApp(<MemoryRouter><WorkflowTemplatesPage /></MemoryRouter>);

    const row = await screen.findByRole('row', { name: /代理入驻/ });
    expect(within(row).getByRole('link', { name: '查看模板' })).toHaveAttribute(
      'href', '/platform/workflow-templates/agent-onboarding/versions/2/designer?metadataScope=APP'
    );
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    expect(await screen.findByRole('menuitem', { name: /发布/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /复制草稿|导出/ })).not.toBeInTheDocument();
  });

  it('restores filters and pagination from the list URL and carries the return context to the designer', async () => {
    const user = userEvent.setup();
    renderWithRoutes('/platform/workflow-templates?keyword=代理&flowMode=GRAPH&status=DRAFT&pageNo=3&pageSize=50');

    await screen.findByRole('row', { name: /代理入驻/ });
    expect(screen.getByPlaceholderText('模板编码 / 名称')).toHaveValue('代理');
    expect(workflowTemplateApiMock.listWorkflowTemplates).toHaveBeenCalledWith({
      metadataScope: 'APP', keyword: '代理', flowMode: 'GRAPH', status: 'DRAFT', pageNo: 3, pageSize: 50
    });
    await user.click(screen.getByRole('link', { name: '编辑草稿' }));
    expect(await screen.findByTestId('return-to')).toHaveTextContent('/platform/workflow-templates?');
    expect(screen.getByTestId('return-to')).toHaveTextContent('pageNo=3');
    expect(screen.getByTestId('return-to')).toHaveTextContent('pageSize=50');
  });

  it('distinguishes the submitted filters from unsaved input and keeps the inspected scope on clear', async () => {
    const user = userEvent.setup();
    renderWithRoutes('/platform/workflow-templates?metadataScope=TENANT&keyword=代理&status=DRAFT');
    await screen.findByRole('row', { name: /代理入驻/ });
    const applied = screen.getByRole('group', { name: '生效中的筛选条件' });
    const keyword = screen.getByPlaceholderText('模板编码 / 名称');
    await user.type(keyword, '变更');
    expect(applied).toHaveTextContent('关键词 代理');
    expect(applied).not.toHaveTextContent('变更');
    await user.click(within(applied).getByRole('button', { name: '清空条件' }));
    await waitFor(() => expect(workflowTemplateApiMock.listWorkflowTemplates).toHaveBeenLastCalledWith({
      metadataScope: 'TENANT', pageNo: 1, pageSize: 20
    }));
    expect(keyword).toHaveValue('');
    expect(screen.queryByRole('group', { name: '生效中的筛选条件' })).toBeNull();
  });

  it('clears restored filters and resets pagination when reset is clicked', async () => {
    const warningSpy = vi.spyOn(console, 'error');
    const user = userEvent.setup();
    renderWithRoutes('/platform/workflow-templates?keyword=代理&flowMode=GRAPH&status=DRAFT&pageNo=3&pageSize=50');
    await screen.findByRole('row', { name: /代理入驻/ });
    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    expect(screen.getByPlaceholderText('模板编码 / 名称')).toHaveValue('');
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    await waitFor(() => expect(workflowTemplateApiMock.listWorkflowTemplates).toHaveBeenLastCalledWith({ metadataScope: 'APP', pageNo: 1, pageSize: 50 }));
    const warnings = warningSpy.mock.calls.filter(([message]) => String(message).includes('circular references'));
    warningSpy.mockRestore();
    expect(warnings).toHaveLength(0);
  });

  it('does not expose publish or archive without publishing permission', async () => {
    deniedPermissions.add('workflow:template:publish');
    const user = userEvent.setup();
    renderWithAntdApp(<MemoryRouter><WorkflowTemplatesPage /></MemoryRouter>);
    const row = await screen.findByRole('row', { name: /代理入驻/ });
    await user.click(within(row).getByRole('button', { name: /更多操作/ }));
    expect(await screen.findByRole('menuitem', { name: /复制草稿/ })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /发布|归档/ })).not.toBeInTheDocument();
  });

  it('publishes and archives selected versions', async () => {
    const user = userEvent.setup();
    renderWithAntdApp(
      <MemoryRouter>
        <WorkflowTemplatesPage />
      </MemoryRouter>
    );

    await screen.findByText('agent-onboarding');
    await user.click(screen.getByRole('button', { name: /更多操作/ }));
    expect(await screen.findByRole('menuitem', { name: /归\s*档/ })).toHaveAttribute('aria-disabled', 'true');
    workflowTemplateApiMock.listWorkflowTemplates.mockResolvedValue({
      ...templatePage(), items: [template({ latestStatus: 'PUBLISHED', publishedVersion: 2 })]
    });
    await user.click(await screen.findByRole('menuitem', { name: /发\s*布/ }));
    await user.click(await screen.findByRole('button', { name: /确\s*定\s*发\s*布/ }));

    await waitFor(() => expect(workflowTemplateApiMock.publishWorkflowTemplate).toHaveBeenCalledWith(
      'agent-onboarding',
      2,'APP',  { expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64), expectedRevisionDigest: 'sha256:' + 'b'.repeat(64) }
    ));

    await screen.findByText('最新发布 v2');
    await user.click(screen.getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /归\s*档/ }));
    await user.click(await screen.findByRole('button', { name: /确\s*定\s*归\s*档/ }));

    await waitFor(() => expect(workflowTemplateApiMock.archiveWorkflowTemplate).toHaveBeenCalledWith(
      'agent-onboarding',
      2
    , 'APP'));
  });

  it('copies the latest version as a new draft and opens the designer', async () => {
    const user = userEvent.setup();
    renderWithRoutes();

    await screen.findByText('agent-onboarding');
    await user.click(screen.getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /复\s*制\s*草\s*稿/ }));
    await user.click(await screen.findByRole('button', { name: /确\s*定\s*复\s*制/ }));

    await waitFor(() => expect(workflowTemplateApiMock.getWorkflowTemplate).toHaveBeenCalledWith(
      'agent-onboarding',
      2
    , 'APP'));
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding',
      expect.objectContaining({
        flowName: '代理入驻',
        metadataScope: 'APP',
        flowMode: 'GRAPH',
        nodes: expect.arrayContaining([
          expect.objectContaining({ nodeKey: 'approval', nodeName: 'Approval' })
        ])
      })
    );
    expect(await screen.findByTestId('current-path')).toHaveTextContent(
      '/platform/workflow-templates/agent-onboarding/versions/3/designer?metadataScope=APP'
    );
  });

  it('allows another copy attempt when the template detail query failed', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockRejectedValueOnce(new ApiError('network', '读取失败'));
    renderWithRoutes();
    await user.click(await screen.findByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /复\s*制\s*草\s*稿/ }));
    const dialog = within(await screen.findByRole('dialog'));
    const confirm = dialog.getByRole('button', { name: /确\s*定\s*复\s*制/ });
    await user.click(confirm);
    expect(await dialog.findByRole('alert')).toHaveTextContent('工作流模板复制失败');
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).not.toHaveBeenCalled();

    await user.click(confirm);
    expect(await screen.findByTestId('current-path')).toHaveTextContent('/versions/3/designer');
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledOnce();
  });

  it('requires checking version history when the result of posting a draft copy is unknown', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockRejectedValueOnce(new ApiError('network', '响应丢失'));
    renderWithRoutes();
    await user.click(await screen.findByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /复\s*制\s*草\s*稿/ }));
    const confirmation = await screen.findByRole('dialog');
    const dialog = within(confirmation);
    const confirm = dialog.getByRole('button', { name: /确\s*定\s*复\s*制/ });
    await user.click(confirm);
    expect(await dialog.findByRole('alert')).toHaveTextContent('复制结果暂时未知，请关闭确认后核对版本历史。');
    expect(confirm).toBeDisabled();
    await user.click(confirm);
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledOnce();
    await user.click(dialog.getByRole('button', { name: /取\s*消/ }));
    await waitFor(() => expect(confirmation).not.toBeInTheDocument());
  });

  it('exports the latest version as a portable JSON file', async () => {
    const user = userEvent.setup();
    renderWithAntdApp(
      <MemoryRouter>
        <WorkflowTemplatesPage />
      </MemoryRouter>
    );

    await screen.findByText('agent-onboarding');
    await user.click(screen.getByRole('button', { name: /更多操作/ }));
    await user.click(await screen.findByRole('menuitem', { name: /导\s*出/ }));

    await waitFor(() => expect(workflowTemplateApiMock.getWorkflowTemplate).toHaveBeenCalledWith(
      'agent-onboarding',
      2
    , 'APP'));
    expect(URL.createObjectURL).toHaveBeenCalledWith(expect.any(Blob));
  });

  it('does not let a late file read overwrite typed input or a reopened import', async () => {
    const user = userEvent.setup();
    renderWithRoutes();
    await screen.findByText('agent-onboarding');
    const open = screen.getByRole('button', { name: /导\s*入\s*模\s*板/ });
    const pendingFile = async () => {
      const file = new File(['{}'], 'slow.json', { type: 'application/json' });
      let resolve!: (text: string) => void;
      const pending = new Promise<string>(done => { resolve = done; });
      file.text = vi.fn(() => pending);
      await user.upload(document.querySelector<HTMLInputElement>('input[type="file"]')!, file);
      await waitFor(() => expect(file.text).toHaveBeenCalled());
      return () => act(async () => { resolve('{"late":true}'); await pending; });
    };
    await user.click(open);
    const raw = screen.getByLabelText('模板 JSON');
    const submit = screen.getByRole('button', { name: '导入为草稿' });
    const finishFirst = await pendingFile();
    expect(submit).toBeDisabled();
    fireEvent.change(raw, { target: { value: '{"manual":true}' } });
    await finishFirst();
    expect(raw).toHaveValue('{"manual":true}');
    expect(submit).toBeEnabled();
    const finishSecond = await pendingFile();
    await user.click(screen.getByRole('button', { name: /取\s*消/ }));
    await waitFor(() => expect(screen.queryByLabelText('模板 JSON')).not.toBeInTheDocument());
    await user.click(open);
    await finishSecond();
    expect(screen.getByLabelText('模板 JSON')).toHaveValue('');
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('keeps import failures inline and retries a rejected submission without duplicate writes', async () => {
    const user = userEvent.setup();
    const payload = serializeWorkflowTemplateExportPayload(buildWorkflowTemplateExportPayload(templateDetail()));
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockRejectedValueOnce(new Error('rejected'));
    renderWithRoutes();
    await screen.findByText('agent-onboarding');
    await user.click(screen.getByRole('button', { name: /导\s*入\s*模\s*板/ }));
    const raw = screen.getByLabelText('模板 JSON');
    const submit = screen.getByRole('button', { name: '导入为草稿' });
    fireEvent.change(raw, { target: { value: payload } });
    fireEvent.click(submit);
    fireEvent.click(submit);
    await waitFor(() => expect(within(screen.getByRole('dialog')).getByText('工作流模板导入失败')).toBeVisible());
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledTimes(1);
    expect(raw).toHaveValue(payload);
    await waitFor(() => expect(raw).toHaveFocus());
    await user.click(submit);
    await waitFor(() => expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledTimes(2));
    expect(await screen.findByTestId('current-path')).toHaveTextContent('agent-onboarding/versions/3/designer');
  });

  it('imports a portable JSON payload as a new draft', async () => {
    const user = userEvent.setup();
    renderWithRoutes();

    await screen.findByText('agent-onboarding');
    await user.click(screen.getByRole('button', { name: /导\s*入\s*模\s*板/ }));
    const field = screen.getByLabelText('模板 JSON');
    expect(field).toHaveAttribute('placeholder', '粘贴 platform.workflow-template.v2 导出 JSON');
    fireEvent.change(field, {
      target: {
        value: serializeWorkflowTemplateExportPayload(buildWorkflowTemplateExportPayload(templateDetail()))
      }
    });
    await user.click(screen.getByRole('button', { name: /导\s*入\s*为\s*草\s*稿/ }));

    await waitFor(() => expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding',
      expect.objectContaining({
        flowName: '代理入驻',
        metadataScope: 'APP',
        flowMode: 'GRAPH'
      })
    ));
    expect(await screen.findByTestId('current-path')).toHaveTextContent(
      '/platform/workflow-templates/agent-onboarding/versions/3/designer?metadataScope=APP'
    );
  });

  it('creates a new graph template draft from an empty catalog', async () => {
    workflowTemplateApiMock.listWorkflowTemplates.mockResolvedValue({
      items: [],
      total: 0,
      pageNo: 1,
      pageSize: 20,
      totalPages: 0,
      hasNext: false
    });
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockResolvedValue(templateDetail({
      flowCode: 'customer-onboarding',
      flowName: 'Customer onboarding',
      version: 1,
      status: 'DRAFT'
    }));
    const user = userEvent.setup();
    renderWithRoutes();

    await screen.findByText('工作流模板');
    await user.click(screen.getByRole('button', { name: /新\s*增\s*模\s*板/ }));
    await user.type(screen.getByLabelText('模板编码'), 'customer-onboarding');
    await user.type(screen.getByLabelText('模板名称'), 'Customer onboarding');
    await user.click(screen.getByRole('button', { name: /创\s*建\s*草\s*稿/ }));

    await waitFor(() => expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledWith(
      'customer-onboarding',
      expect.objectContaining({
        flowName: 'Customer onboarding',
        metadataScope: 'APP',
        flowMode: 'GRAPH',
        nodes: [expect.objectContaining({ nodeKey: 'start', nodeType: 'START' }), expect.objectContaining({ nodeKey: 'end', nodeType: 'END' })],
        graphDefinition: expect.objectContaining({
          edges: [expect.objectContaining({ sourceNodeKey: 'start', targetNodeKey: 'end' })]
        })
      })
    ));
    expect(await screen.findByTestId('current-path')).toHaveTextContent(
      '/platform/workflow-templates/customer-onboarding/versions/1/designer?metadataScope=APP'
    );
  });

  it('keeps template modal forms mounted without disconnected form warnings', async () => {
    const consoleErrorSpy = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const user = userEvent.setup();
    try {
      renderWithAntdApp(
        <MemoryRouter>
          <WorkflowTemplatesPage />
        </MemoryRouter>
      );

      await screen.findByText('agent-onboarding');
      await user.click(screen.getByRole('button', { name: /新\s*增\s*模\s*板/ }));
      await user.click(screen.getByRole('button', { name: /取\s*消/ }));
      await user.click(screen.getByRole('button', { name: /导\s*入\s*模\s*板/ }));
      await user.click(screen.getByRole('button', { name: /取\s*消/ }));

      const disconnectedFormWarnings = consoleErrorSpy.mock.calls
        .filter(([message]) => String(message).includes('Instance created by `useForm` is not connected'));
      expect(disconnectedFormWarnings).toHaveLength(0);
    } finally {
      consoleErrorSpy.mockRestore();
    }
  });
});

function renderWithRoutes(initialEntry = '/platform/workflow-templates') {
  renderWithAntdApp(
    <MemoryRouter initialEntries={[initialEntry]}>
      <Routes>
        <Route path="/platform/workflow-templates" element={<WorkflowTemplatesPage />} />
        <Route path="*" element={<CurrentPath />} />
      </Routes>
    </MemoryRouter>
  );
}

function renderWithAntdApp(children: ReactNode) {
  return render(<AntdApp>{children}</AntdApp>);
}

function CurrentPath() {
  const location = useLocation();
  return <><div data-testid="current-path">{location.pathname}{location.search}</div><div data-testid="return-to">{location.state?.returnTo}</div></>;
}

function templatePage() {
  return {
    items: [template()],
    total: 1,
    pageNo: 1,
    pageSize: 20,
    totalPages: 1,
    hasNext: false
  };
}

function template(overrides: Record<string, unknown> = {}) {
  return {
    flowCode: 'agent-onboarding',
    flowName: '代理入驻',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    latestVersion: 2,
    latestStatus: 'DRAFT',
    publishedVersion: 1,
    publishedAt: '2026-08-26T08:00:00Z',
    updatedAt: '2026-08-26T09:00:00Z',
    ...overrides
  };
}

function templateDetail(overrides: Record<string, unknown> = {}): WorkflowTemplateDetail {
  return {
    authoringDigest: 'sha256:' + 'a'.repeat(64), revisionDigest: 'sha256:' + 'b'.repeat(64),
    flowCode: 'agent-onboarding',
    flowName: '代理入驻',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 2,
    status: 'PUBLISHED',
    nodes: [
      {
        nodeKey: 'approval',
        nodeType: 'APPROVAL',
        nodeName: 'Approval',
        ownerType: 'PLATFORM',
        viewCode: 'approval',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'approve', label: 'approve', direction: 'output' },
            { portKey: 'reject', label: 'reject', direction: 'output' }
          ]
        }
      }
    ],
    graphDefinition: {
      edges: [],
      limits: {},
      designerPayload: {
        nodes: {
          approval: { x: 80, y: 120, width: 180, height: 72 }
        }
      }
    },
    ...overrides
  };
}

it('does not publish when exact server detail lacks required write digests', async () => {
  const user = userEvent.setup();
  workflowTemplateApiMock.listWorkflowTemplates.mockResolvedValue(templatePage());
  workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ authoringDigest: undefined, revisionDigest: undefined }));
  workflowTemplateApiMock.publishWorkflowTemplate.mockClear();
  renderWithAntdApp(<MemoryRouter><WorkflowTemplatesPage /></MemoryRouter>);
  await screen.findByText('agent-onboarding');
  await user.click(screen.getByRole('button', { name: /更多操作/ }));
  await user.click(await screen.findByRole('menuitem', { name: /发\s*布/ }));
  await user.click(await screen.findByRole('button', { name: /确\s*定\s*发\s*布/ }));
  const confirmation = await screen.findByRole('dialog');
  expect(await within(confirmation).findByRole('alert')).toHaveTextContent('缺少服务器版本校验信息，请重新加载后再保存或发布');
  expect(workflowTemplateApiMock.publishWorkflowTemplate).not.toHaveBeenCalled();
});
