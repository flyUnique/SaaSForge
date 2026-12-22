import { selectWorkflowOption } from '../../features/workflow-designer/workflowSelectTestUtils';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkflowTemplateDesignerPage } from './WorkflowTemplateDesignerPage';
import type { AgentDefinitionDetail } from '../../entities/agent/types';
import type { WorkflowDesignerDocument } from '../../features/workflow-designer/workflowDesignerModel';
import { ApiError, StaleAuthSessionError } from '../../shared/api/httpClient';

const workflowTemplateApiMock = vi.hoisted(() => ({
  createWorkflowTemplateDraft: vi.fn(),
  getWorkflowTemplate: vi.fn(),
  publishWorkflowTemplate: vi.fn(),
  updateWorkflowTemplateDraft: vi.fn(),
  validateWorkflowTemplateDraft: vi.fn()
}));
const workflowDesignerCatalogApiMock = vi.hoisted(() => ({
  getWorkflowDesignerCatalog: vi.fn()
}));
const designerAnalysisApiMock = vi.hoisted(() => ({ analyzeWorkflowDesigner: vi.fn(), testWorkflowDesignerNode: vi.fn(), getWorkflowDesignerNodeTest: vi.fn() }));
const agentApiMock = vi.hoisted(() => ({
  getAgentDefinition: vi.fn(),
  listAgentCapabilities: vi.fn(),
  listAgentDefinitions: vi.fn()
}));
const cozeDesignerMock = vi.hoisted(() => ({
  flush: vi.fn()
}));

const authMock = vi.hoisted(() => ({
  me: { app: { appId: 'app-1' }, tenant: { tenantId: 'tenant-1', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: 'user-1', displayName: 'Fixture', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], dataScopes: ['agent:definition', 'agent:capability'].map(resourceCode => ({ resourceCode, scopeType: 'ALL', bindingId: null })), primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
  permissionsSet: new Set(['workflow:template:edit']), rolesSet: new Set(), isAuthenticated: true
}));
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => authMock }));
vi.mock('../../shared/api/workflowTemplateApi', async () => ({ ...await vi.importActual<typeof import('../../shared/api/workflowTemplateApi')>('../../shared/api/workflowTemplateApi'), ...workflowTemplateApiMock }));
vi.mock('../../shared/api/workflowDesignerCatalogApi', () => workflowDesignerCatalogApiMock);
vi.mock('../../shared/api/agentApi', () => agentApiMock);
vi.mock('../../shared/api/workflowDesignerAnalysisApi', () => designerAnalysisApiMock);
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));
vi.mock('../../features/workflow-designer/CozeWorkflowDesigner', async () => {
  const { forwardRef, useImperativeHandle, useLayoutEffect, useRef } = await vi.importActual<typeof import('react')>('react');
  const { focusWorkflowDiagnosticField } = await import('../../features/workflow-designer/workflowDiagnosticFocus');
  return {
    CozeWorkflowDesigner: forwardRef(({
      document,
      editable,
      focusRequest,
      unavailableNodeTypes,
      properties,
      onChange,
      onSelectionChange
    }: {
      document: WorkflowDesignerDocument;
      editable: boolean;
      focusRequest?: {
        requestId: number;
        selection:
          | { type: 'node'; nodeKey: string }
          | { type: 'edge'; edgeKey: string }
          | { type: 'none' };
      };
      unavailableNodeTypes?: Partial<Record<string, string>>;
      properties?: { content: ReactNode; focus?: { field?: string; requestId: number } };
      onChange?: (next: WorkflowDesignerDocument) => void;
      onSelectionChange?: (selection:
        | { type: 'node'; nodeKey: string }
        | { type: 'edge'; edgeKey: string }) => void;
    }, ref) => {
      useImperativeHandle(ref, () => ({ flush: cozeDesignerMock.flush }), []);
      const propertiesRoot = useRef<HTMLDivElement>(null);
      useLayoutEffect(() => {
        if (propertiesRoot.current && properties?.focus) focusWorkflowDiagnosticField(propertiesRoot.current, properties.focus.field);
      }, [properties?.focus]);
      return (
        <div
          data-testid="mock-coze-designer"
          data-flow-code={document.flowCode}
          data-editable={String(editable)}
          data-agent-unavailable={unavailableNodeTypes?.AGENT}
          data-focus={focusRequest?.selection.type === 'node'
            ? `node:${focusRequest.selection.nodeKey}:${focusRequest.requestId}`
            : focusRequest?.selection.type === 'edge'
              ? `edge:${focusRequest.selection.edgeKey}:${focusRequest.requestId}`
              : undefined}
        >
          <button
            type="button"
            onClick={() => onChange?.({ ...document, flowName: 'Agent onboarding edited' })}
          >
            模拟编辑流程
          </button>
          {document.nodes.map((node) => (
            <button
              key={node.nodeKey}
              type="button"
              onClick={() => onSelectionChange?.({ type: 'node', nodeKey: node.nodeKey })}
            >
              选择 {node.nodeKey}
            </button>
          ))}
          {document.edges.map((edge) => (
            <button
              key={edge.edgeKey}
              type="button"
              onClick={() => onSelectionChange?.({ type: 'edge', edgeKey: edge.edgeKey })}
            >
              选择边 {edge.edgeKey}
            </button>
          ))}
          {properties ? <div ref={propertiesRoot} data-testid="workflow-properties">{properties.content}</div> : null}
        </div>
      );
    })
  };
});

describe('WorkflowTemplateDesignerPage', () => {
  beforeEach(() => {
    window.localStorage.clear();
    designerAnalysisApiMock.analyzeWorkflowDesigner.mockImplementation(async (request) => ({
      templateId: '1', flowCode: request.flowCode, version: request.version, authoringDigest: 'a', revisionDigest: 'r',
      nativeConditionAvailable: false, nodes: [], edges: [], diagnostics: []
    }));
    authMock.permissionsSet = new Set(['workflow:template:edit', 'agent:definition:read', 'agent:capability:read']);
    authMock.me.tenant.tenantId = 'tenant-1';
    authMock.me.principal.principalId = 'user-1';
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail());
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockResolvedValue(templateDetail({ version: 3 }));
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockResolvedValue(templateDetail({
      flowName: 'Agent onboarding edited'
    }));
    workflowTemplateApiMock.validateWorkflowTemplateDraft.mockResolvedValue({
      valid: true,
      errors: []
    });
    workflowTemplateApiMock.publishWorkflowTemplate.mockResolvedValue(templateDetail({
      status: 'PUBLISHED'
    }));
    workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog.mockResolvedValue({
      sandboxTemplates: [
        { metadataScope: 'APP', code: 'node-runtime', version: 2, displayName: 'Node runtime' }
      ],
      sandboxProfiles: [
        { metadataScope: 'GLOBAL', code: 'standard', version: 1, displayName: 'Standard' }
      ],
      sandboxProviderRoutes: [
        { metadataScope: 'GLOBAL', code: 'local-process', version: 1, displayName: 'Local process' }
      ],
      loopReducerKeys: ['collect-all'], nodeCapabilities: [], toolCapabilities: []
    });
    agentApiMock.listAgentDefinitions.mockResolvedValue({ items: [], nextDefinitionId: undefined });
    agentApiMock.listAgentCapabilities.mockResolvedValue({
      items: [],
      nextCapabilityVersionId: undefined
    });
    agentApiMock.getAgentDefinition.mockResolvedValue({
      definition: {},
      releases: [],
      aliases: []
    });
    cozeDesignerMock.flush.mockResolvedValue(undefined);
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.restoreAllMocks();
  });

  it('focuses the precise field from a backend diagnostic and opens the inspector', async () => {
    workflowTemplateApiMock.validateWorkflowTemplateDraft.mockResolvedValue({ valid: false, errors: [{ code: 'NAME', message: '请补全节点名称', nodeKey: 'collect', field: 'nodeName' }] });
    renderDesignerPage();
    await screen.findByDisplayValue('Agent onboarding');
    fireEvent.click(screen.getByRole('button', { name: /检\s*查\s*问\s*题/ }));
    fireEvent.click(await screen.findByRole('button', { name: '请补全节点名称' }));
    await waitFor(() => expect(screen.getByLabelText('节点名称')).toHaveFocus());
  });

  it('preserves invalid typed parameter input across selection and prevents saving the older value', async () => {
    const detail = templateDetail();
    detail.nodes[1] = { ...detail.nodes[1], ownerType: 'PLATFORM', config: { capabilityCode: 'lookup', capabilityVersion: 1, arguments: { count: 1 } }, nodeType: 'TOOL', extension: { ...detail.nodes[1].extension } };
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(detail);
    designerAnalysisApiMock.analyzeWorkflowDesigner.mockResolvedValue({ templateId: '1', flowCode: detail.flowCode, version: 2, authoringDigest: 'a', revisionDigest: 'r', nativeConditionAvailable: false, diagnostics: [], edges: [], nodes: [{
      nodeKey: 'collect', inputFields: [], outputPorts: [], availableInputs: [], inputAvailable: true, testModes: ['ARGUMENTS'],
      argumentsSchema: { type: 'object', properties: { count: { type: 'integer', title: '数量' } } }, argumentFields: []
    }] });
    renderDesignerPage();
    fireEvent.click(await screen.findByRole('button', { name: '选择 collect' }));
    const input = await screen.findByLabelText('数量固定值');
    fireEvent.change(input, { target: { value: '1x' } });
    fireEvent.click(screen.getByRole('button', { name: '选择 start' }));
    fireEvent.click(screen.getByRole('button', { name: '选择 collect' }));
    expect(screen.getByLabelText('数量固定值')).toHaveValue('1x');
    fireEvent.click(screen.getByRole('button', { name: '选择 start' }));
    fireEvent.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    await waitFor(() => expect(screen.getByLabelText('数量固定值')).toHaveFocus());
    expect(screen.queryByRole('dialog', { name: '检查结果' })).not.toBeInTheDocument();
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '查看检查结果' }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃未完成的输入' }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃输入' }));
    expect(screen.getByLabelText('数量固定值')).toHaveValue('1');
  });

  it('restores incomplete field edits after a page reload with their scoped local draft', async () => {
    renderDesignerPage();
    fireEvent.click(await screen.findByRole('button', { name: '选择 collect' }));
    fireEvent.click(screen.getByText('高级配置'));
    fireEvent.change(screen.getByLabelText('节点配置 JSON'), { target: { value: '{restore-this' } });
    cleanup();
    renderDesignerPage();
    fireEvent.click(await screen.findByRole('button', { name: '恢复草稿' }));
    fireEvent.click(screen.getByRole('button', { name: '选择 collect' }));
    expect(screen.getByLabelText('节点配置 JSON')).toHaveValue('{restore-this');
    fireEvent.click(screen.getByRole('button', { name: /保存草稿/ }));
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('keeps an application responsibility code and blocks saving an invalid pending edit', async () => {
    const detail = templateDetail();
    detail.nodes[1] = { ...detail.nodes[1], ownerType: 'APP_REVIEWER' };
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(detail);
    renderDesignerPage();
    fireEvent.click(await screen.findByRole('button', { name: '选择 collect' }));
    expect(screen.getByRole('combobox', { name: '执行主体' })).toHaveValue('APP_REVIEWER');
    fireEvent.change(screen.getByRole('combobox', { name: '执行主体' }), { target: { value: 'app reviewer' } });
    fireEvent.click(screen.getByRole('button', { name: '选择 start' }));
    fireEvent.click(screen.getByRole('button', { name: '选择 collect' }));
    expect(screen.getByRole('combobox', { name: '执行主体' })).toHaveValue('app reviewer');
    fireEvent.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
    fireEvent.change(screen.getByRole('combobox', { name: '执行主体' }), { target: { value: 'APP_OPERATOR' } });
    fireEvent.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      expect.any(String), expect.any(Number), expect.objectContaining({
        nodes: expect.arrayContaining([expect.objectContaining({ nodeKey: 'collect', ownerType: 'APP_OPERATOR' })])
      })
    ));
  });

  it('blocks saving invalid advanced JSON and retains it when changing nodes', async () => {
    renderDesignerPage();
    fireEvent.click(await screen.findByRole('button', { name: '选择 collect' }));
    fireEvent.click(screen.getByText('高级配置'));
    fireEvent.change(screen.getByLabelText('节点配置 JSON'), { target: { value: '{incomplete' } });
    fireEvent.click(screen.getByRole('button', { name: '选择 start' }));
    fireEvent.click(screen.getByRole('button', { name: '选择 collect' }));
    expect(screen.getByLabelText('节点配置 JSON')).toHaveValue('{incomplete');
    fireEvent.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    await waitFor(() => expect(screen.getByLabelText('节点配置 JSON')).toHaveFocus());
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '查看检查结果' }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃未完成的输入' }));
    fireEvent.click(await screen.findByRole('button', { name: '放弃输入' }));
    expect(screen.getByLabelText('节点配置 JSON')).not.toHaveValue('{incomplete');
  });

  it('blocks publication when authoring analysis finds a runtime-unavailable mapping', async () => {
    designerAnalysisApiMock.analyzeWorkflowDesigner.mockResolvedValue({ templateId: '1', flowCode: 'agent-onboarding', version: 2, authoringDigest: 'a', revisionDigest: 'r', nativeConditionAvailable: false, nodes: [], edges: [], diagnostics: [{ code: 'WORKFLOW_INPUT_MAPPING_RUNTIME_UNAVAILABLE', message: '运行尚未支持字段映射', edgeKey: 'start-success-collect', field: 'inputMapping' }] });
    renderDesignerPage();
    await screen.findByDisplayValue('Agent onboarding');
    fireEvent.click(screen.getByRole('button', { name: /发\s*布/ }));
    await screen.findByText('后端校验未通过');
    expect(workflowTemplateApiMock.publishWorkflowTemplate).not.toHaveBeenCalled();
  });

  it('loads template version and renders editable designer', async () => {
    renderDesignerPage();

    expect(await screen.findByDisplayValue('Agent onboarding')).toBeInTheDocument();
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute('data-flow-code', 'agent-onboarding');
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute('data-editable', 'true');
    expect(workflowTemplateApiMock.getWorkflowTemplate).toHaveBeenCalledWith('agent-onboarding', 2, 'APP');
    expect(workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog).toHaveBeenCalledTimes(1);
  });

  it('shows and requests the explicitly selected tenant author owner', async () => {
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ metadataScope: 'TENANT' }));
    renderDesignerPage('/platform/workflow-templates/agent-onboarding/versions/2/designer?metadataScope=TENANT');
    expect(await screen.findByDisplayValue('Agent onboarding')).toBeInTheDocument();
    expect(within(screen.getByRole('region', { name: '流程设计工具栏' })).getByText('当前租户')).toBeInTheDocument();
    expect(workflowTemplateApiMock.getWorkflowTemplate).toHaveBeenCalledWith('agent-onboarding', 2, 'TENANT');
    expect(workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog).toHaveBeenCalledWith('TENANT');
  });

  it('rejects an author route without metadataScope before reading a template', async () => {
    renderDesignerPage('/platform/workflow-templates/agent-onboarding/versions/2/designer');
    expect(await screen.findByText('工作流设计器地址无效')).toBeInTheDocument();
    expect(workflowTemplateApiMock.getWorkflowTemplate).not.toHaveBeenCalled();
  });

  it('edits the name once in the toolbar and opens technical information only from help', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    const toolbar = await screen.findByRole('region', { name: '流程设计工具栏' });
    const name = within(toolbar).getByRole('textbox', { name: '流程名称' });
    expect(screen.getAllByRole('textbox', { name: '流程名称' })).toHaveLength(1);
    expect(within(toolbar).queryByRole('heading', { name: 'Agent onboarding' })).not.toBeInTheDocument();
    expect(within(toolbar).getByText('草稿')).toBeInTheDocument();
    expect(within(toolbar).getByText('已保存')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: '使用帮助' })).not.toBeInTheDocument();
    await user.type(name, ' revised');
    expect(within(toolbar).getByText('未保存')).toBeInTheDocument();
    await user.click(within(toolbar).getByRole('button', { name: '使用帮助' }));
    expect(await screen.findByRole('dialog', { name: '使用帮助' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '关闭帮助' }));
    await user.click(screen.getByRole('button', { name: /保存草稿/ }));
    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding', 2, expect.objectContaining({ flowName: 'Agent onboarding revised' })
    ));
  });

  it('creates a new editable version from the published snapshot and follows the returned version', async () => {
    const published = templateDetail({ status: 'PUBLISHED', version: 2 });
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValueOnce(published)
      .mockResolvedValueOnce(templateDetail({ version: 7 }));
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockResolvedValueOnce(templateDetail({ version: 7 }));
    const user = userEvent.setup();
    renderDesignerPage();

    const create = await screen.findByRole('button', { name: /创建新版本/ });
    expect(screen.getByLabelText('流程名称')).toBeDisabled();
    expect(screen.queryByRole('button', { name: /保存草稿/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /发布版本/ })).not.toBeInTheDocument();
    await user.click(create);

    await waitFor(() => expect(workflowTemplateApiMock.getWorkflowTemplate).toHaveBeenLastCalledWith('agent-onboarding', 7, 'APP'));
    expect(screen.getByLabelText('流程名称')).toBeEnabled();
    expect(screen.getByText('v7')).toBeInTheDocument();
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledWith('agent-onboarding', expect.objectContaining({
      flowName: 'Agent onboarding', nodes: published.nodes, graphDefinition: published.graphDefinition
    }));
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('prepares the saved revision before showing publication summary and cancels without publishing', async () => {
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockImplementation(async (_flow, _version, draft) =>
      templateDetail({ ...draft, authoringDigest: 'sha256:162c166ec857e2980cb323eedc1b87299e356a8db6fd13a9d7c28c2aabf9cc54', revisionDigest: 'sha256:848cd0ed33ca185a2f271d36eb2d223a4e2c0e8ee2fb55f3a3f60df6e19f9479' }));
    const user = userEvent.setup();
    renderDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' revised');
    await user.click(screen.getByRole('button', { name: /发布版本/ }));

    const summary = await screen.findByRole('dialog', { name: '确认发布版本' });
    expect(within(summary).getByText('Agent onboarding revised')).toBeInTheDocument();
    await waitFor(() => expect(within(summary).getByText(/发布不会自动启动流程.*优先使用当前租户/)).toBeVisible());
    expect(within(summary).getByText('v2')).toBeInTheDocument();
    expect(within(summary).getByText('3 个节点 · 2 条连线')).toBeInTheDocument();
    expect(workflowTemplateApiMock.validateWorkflowTemplateDraft).toHaveBeenCalledWith(expect.objectContaining({ flowName: 'Agent onboarding revised' }));
    expect(workflowTemplateApiMock.publishWorkflowTemplate).not.toHaveBeenCalled();
    expect(screen.getByLabelText('流程名称')).toBeDisabled();
    await user.click(within(summary).getByRole('button', { name: '继续编辑' }));
    expect(workflowTemplateApiMock.publishWorkflowTemplate).not.toHaveBeenCalled();
    expect(screen.getByLabelText('流程名称')).toBeEnabled();
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding revised');
    expect(screen.getByRole('status')).toHaveTextContent('已保存');
  });

  it('locks editing and saving while awaiting publication confirmation and submitting it', async () => {
    const user = userEvent.setup();
    let resolvePublish!: (value: unknown) => void;
    workflowTemplateApiMock.publishWorkflowTemplate.mockReturnValueOnce(new Promise(resolve => { resolvePublish = resolve; }));
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValueOnce(templateDetail({ authoringDigest: 'sha256:f55ff16f66f43360266b95db6f8fec01d76031054306ae4a4b380598f6cfd114', revisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' }));
    renderDesignerPage();
    await screen.findByLabelText('流程名称');
    await user.click(screen.getByRole('button', { name: /发布版本/ }));

    const summary = await screen.findByRole('dialog', { name: '确认发布版本' });
    const name = screen.getByLabelText('流程名称');
    const save = screen.getByRole('button', { name: /保存草稿/ });
    expect(name).toBeDisabled();
    expect(save).toBeDisabled();
    fireEvent.change(name, { target: { value: 'Unexpected revision' } });
    fireEvent.click(save);
    await user.click(within(summary).getByRole('button', { name: /确定发布/ }));
    fireEvent.click(within(summary).getByRole('button', { name: /确定发布/ }));

    expect(within(summary).getByRole('button', { name: '继续编辑' })).toBeDisabled();
    expect(name).toBeDisabled();
    expect(save).toBeDisabled();
    expect(name).toHaveValue('Agent onboarding');
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
    expect(workflowTemplateApiMock.publishWorkflowTemplate).toHaveBeenCalledTimes(1);
    expect(workflowTemplateApiMock.publishWorkflowTemplate).toHaveBeenCalledWith('agent-onboarding', 2,'APP',  { expectedAuthoringDigest: 'sha256:f55ff16f66f43360266b95db6f8fec01d76031054306ae4a4b380598f6cfd114', expectedRevisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' });
    await act(async () => resolvePublish(templateDetail({ status: 'PUBLISHED' })));
    expect(screen.getByText('已发布')).toBeInTheDocument();
  });

  it('retries creating a new version after a failure without changing the published snapshot', async () => {
    const published = templateDetail({ status: 'PUBLISHED' });
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValueOnce(published)
      .mockResolvedValueOnce(templateDetail({ version: 7 }));
    workflowTemplateApiMock.createWorkflowTemplateDraft.mockRejectedValueOnce(new Error('network unavailable'))
      .mockResolvedValueOnce(templateDetail({ version: 7 }));
    const user = userEvent.setup();
    renderDesignerPage();
    await user.click(await screen.findByRole('button', { name: /创建新版本/ }));

    await screen.findByText('创建新版本失败，请重试。');
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding');
    expect(screen.getByText('已发布')).toBeInTheDocument();
    const retry = screen.getByRole('button', { name: /创建新版本/ });
    expect(retry).toBeEnabled();
    await user.click(retry);

    await waitFor(() => expect(screen.getByLabelText('流程名称')).toBeEnabled());
    expect(screen.getByText('v7')).toBeInTheDocument();
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenCalledTimes(2);
    expect(workflowTemplateApiMock.createWorkflowTemplateDraft).toHaveBeenLastCalledWith('agent-onboarding', expect.objectContaining({ nodes: published.nodes, graphDefinition: published.graphDefinition }));
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('hands properties to the selected Coze node and exposes diagnostics from the toolbar', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    expect(screen.queryByTestId('workflow-properties')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '选择 collect' }));
    expect(screen.getByTestId('workflow-properties')).toHaveTextContent('表单配置');
    await user.click(screen.getByRole('button', { name: '查看检查结果' }));
    expect(screen.getByRole('dialog', { name: '检查结果' })).toHaveTextContent('暂无错误。');
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('saves current designer document as draft', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: '模拟编辑流程' }));
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));

    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding',
      2,
      expect.objectContaining({
        flowName: 'Agent onboarding edited',
        metadataScope: 'APP',
        flowMode: 'GRAPH',
        graphDefinition: expect.objectContaining({
          edges: expect.arrayContaining([
            expect.objectContaining({
              sourceNodeKey: 'start',
              sourcePort: 'success',
              targetNodeKey: 'collect'
            })
          ])
        })
      })
    ));
  });

  it('saves an incomplete graph draft without requiring publish validation to pass', async () => {
    const incomplete = templateDetail();
    incomplete.nodes = [incomplete.nodes[0]];
    incomplete.graphDefinition = {
      ...incomplete.graphDefinition,
      edges: []
    };
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(incomplete);
    const user = userEvent.setup();
    renderDesignerPage();

    await user.click(await screen.findByRole('button', { name: '查看检查结果' }));
    await screen.findByText('工作流至少需要一个 END 节点');
    await user.click(screen.getByRole('button', { name: '关闭' }));
    const save = screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ });
    expect(save).toBeEnabled();
    await user.click(save);

    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding',
      2,
      expect.objectContaining({
        nodes: [expect.objectContaining({ nodeKey: 'start' })],
        graphDefinition: expect.objectContaining({ edges: [] })
      })
    ));
  });

  it('requests a connected end node from the incomplete-draft diagnostic', async () => {
    const incomplete = templateDetail();
    incomplete.nodes = [incomplete.nodes[0]];
    incomplete.graphDefinition = {
      ...incomplete.graphDefinition,
      edges: []
    };
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(incomplete);
    const user = userEvent.setup();
    renderDesignerPage();

    await user.click(await screen.findByRole('button', { name: '查看检查结果' }));
    expect(await screen.findByText('工作流至少需要一个 END 节点')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '添加结束节点' }));

    expect(screen.getByRole('button', { name: '选择 end-1' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '选择边 start-success-end-1' })).toBeInTheDocument();
  });

  it('blocks saving a draft containing a runtime-disabled node until it is removed', async () => {
    const legacy = templateDetail();
    legacy.nodes.splice(1, 0, {
      nodeKey: 'legacy_subflow',
      nodeType: 'SUB_WORKFLOW',
      nodeName: 'Legacy subflow',
      ownerType: 'PLATFORM',
      viewCode: 'legacy-subflow',
      sortNo: 15,
      required: true,
      nextRules: {},
      actionSchema: {},
      config: { flowCode: 'legacy-child', unknownOption: 'keep-me' },
      extension: {

        ports: [
          { portKey: 'in', label: '输入', direction: 'input' },
          { portKey: 'success', label: '成功', direction: 'output' }
        ]
      }
    });
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(legacy);
    const user = userEvent.setup();
    renderDesignerPage();

    await user.click(await screen.findByRole('button', { name: '查看检查结果' }));
    await screen.findByText('SUB_WORKFLOW 当前尚未启用，保存或发布前请移除该节点');
    await user.click(screen.getByRole('button', { name: '关闭' }));
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));

    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
    expect(await screen.findByText('请移除尚未启用的节点，再保存草稿')).toBeInTheDocument();
  });

  it('edits selected node properties before saving draft', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: '选择 collect' }));
    await user.click(screen.getByText('高级配置'));
    const nodeNameInput = await screen.findByLabelText('节点名称');
    await user.clear(nodeNameInput);
    await user.type(nodeNameInput, 'Collect customer form');
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));

    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding',
      2,
      expect.objectContaining({
        nodes: expect.arrayContaining([
          expect.objectContaining({
            nodeKey: 'collect',
            nodeType: 'FORM',
            nodeName: 'Collect customer form'
          })
        ])
      })
    ));
  });

  it('shows backend validation errors without saving', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.validateWorkflowTemplateDraft.mockResolvedValue({
      valid: false,
      errors: [
        {
          code: 'WORKFLOW_EDGE_TARGET_MISSING',
          message: '边 start-success-collect 的目标节点不存在',
          edgeKey: 'start-success-collect',
          field: 'targetNodeKey'
        }
      ]
    });
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: /检\s*查\s*问\s*题/ }));

    const diagnostic = await screen.findByRole('button', {
      name: '边 start-success-collect 的目标节点不存在'
    });
    await user.click(diagnostic);

    await waitFor(() => expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute(
      'data-focus',
      'edge:start-success-collect:1'
    ));
    expect(screen.getByText('路径：success')).toBeInTheDocument();
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('keeps a failed check visible in the results drawer and lets the author retry there', async () => {
    workflowTemplateApiMock.validateWorkflowTemplateDraft
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ valid: true, errors: [] });
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: /检\s*查\s*问\s*题/ }));
    const results = await screen.findByRole('dialog', { name: '检查结果' });
    expect(results).toHaveTextContent('后端校验失败');
    await user.click(screen.getByRole('button', { name: '重试校验' }));
    await waitFor(() => expect(results).toHaveTextContent('后端编译校验通过'));
    expect(results).not.toHaveTextContent('后端校验失败');
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('does not replace another template with a save response after navigation', async () => {
    const user = userEvent.setup();
    let resolveSave!: (value: unknown) => void;
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockReturnValueOnce(new Promise(resolve => { resolveSave = resolve; }));
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValueOnce(templateDetail()).mockResolvedValueOnce(templateDetail({ flowCode: 'second-agent-flow', flowName: 'Second flow', version: 3 }));
    renderNavigableDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' saving');
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    await user.click(screen.getByRole('button', { name: '切换模板' }));
    await screen.findByDisplayValue('Second flow');
    await act(async () => resolveSave(templateDetail({ flowName: 'Agent onboarding saving' })));
    expect(screen.getByLabelText('流程名称')).toHaveValue('Second flow');
  });

  it('recovers only the matching user and tenant draft and retains its original revision', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ revisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' }));
    renderDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' recovered');
    cleanup();
    authMock.me.tenant.tenantId = 'tenant-2';
    renderDesignerPage();
    await screen.findByLabelText('流程名称');
    expect(screen.queryByRole('button', { name: '恢复草稿' })).not.toBeInTheDocument();
    cleanup();
    authMock.me.tenant.tenantId = 'tenant-1';
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ revisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4' }));
    renderDesignerPage();
    await user.click(await screen.findByRole('button', { name: '恢复草稿' }));
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding recovered');
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith('agent-onboarding', 2, expect.objectContaining({ expectedRevisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' })));
  });

  it('allows a publish-only account to publish a clean draft without writing it', async () => {
    authMock.permissionsSet = new Set(['workflow:template:publish']);
    const user = userEvent.setup();
    renderDesignerPage();
    expect(await screen.findByLabelText('流程名称')).toBeDisabled();
    await user.click(screen.getByRole('button', { name: /发\s*布\s*版\s*本/ }));
    await user.click(await screen.findByRole('button', { name: /确\s*定\s*发\s*布/ }));
    await waitFor(() => expect(workflowTemplateApiMock.publishWorkflowTemplate).toHaveBeenCalled());
    expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).not.toHaveBeenCalled();
  });

  it('locks editing during save and keeps the newly saved revision after publish validation fails', async () => {
    const user = userEvent.setup();
    let resolveSave!: (value: unknown) => void;
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ revisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' }));
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockReturnValueOnce(new Promise(resolve => { resolveSave = resolve; }));
    workflowTemplateApiMock.validateWorkflowTemplateDraft.mockResolvedValueOnce({ valid: false, errors: [] });
    renderDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' edited');
    await user.click(screen.getByRole('button', { name: /发\s*布\s*版\s*本/ }));
    expect(screen.getByLabelText('流程名称')).toBeDisabled();
    await act(async () => resolveSave(templateDetail({ flowName: 'Agent onboarding edited', revisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4' })));
    await screen.findByText('后端校验未通过');
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding edited');
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));
    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenLastCalledWith('agent-onboarding', 2, expect.objectContaining({ expectedRevisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4' })));
  });

  it('saves edited content before validating and publishing its returned revision', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail({ authoringDigest: 'sha256:f55ff16f66f43360266b95db6f8fec01d76031054306ae4a4b380598f6cfd114', revisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' }));
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockImplementation(async (_flow, _version, draft) =>
      templateDetail({ ...draft, authoringDigest: 'sha256:2c3a4249d77070058649dbd822dcaf7957586fce428cfb2ca88b94741eda8b07', revisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4' }));
    renderDesignerPage();
    const name = await screen.findByLabelText('流程名称');
    await user.type(name, ' revised');
    await user.click(screen.getByRole('button', { name: /发\s*布\s*版\s*本/ }));
    await user.click(await screen.findByRole('button', { name: /确\s*定\s*发\s*布/ }));
    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding', 2, expect.objectContaining({ flowName: 'Agent onboarding revised', expectedAuthoringDigest: 'sha256:f55ff16f66f43360266b95db6f8fec01d76031054306ae4a4b380598f6cfd114', expectedRevisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828' })
    ));
    expect(workflowTemplateApiMock.validateWorkflowTemplateDraft).toHaveBeenCalledWith(expect.objectContaining({ flowName: 'Agent onboarding revised' }));
    expect(workflowTemplateApiMock.publishWorkflowTemplate).toHaveBeenCalledWith('agent-onboarding', 2,'APP',  { expectedAuthoringDigest: 'sha256:2c3a4249d77070058649dbd822dcaf7957586fce428cfb2ca88b94741eda8b07', expectedRevisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4' });
  });

  it('keeps local edits and prevents publication when saving conflicts', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockRejectedValue(new ApiError('validation', 'conflict', 409));
    renderDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' local');
    await user.click(screen.getByRole('button', { name: /发\s*布\s*版\s*本/ }));
    await screen.findByText(/本地修改已保留/);
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding local');
    expect(workflowTemplateApiMock.publishWorkflowTemplate).not.toHaveBeenCalled();
  });

  it('protects unsaved edits when leaving the designer', async () => {
    const user = userEvent.setup();
    renderDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' local');
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
    await user.click(screen.getByRole('button', { name: /返\s*回/ }));
    expect(await screen.findByRole('button', { name: '继续编辑' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding local');
  });

  it('keeps the saved revision recoverable when publication conflicts after confirmation', async () => {
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockImplementation(async (_flow, _version, draft) =>
      templateDetail({ ...draft, authoringDigest: 'sha256:2c3a4249d77070058649dbd822dcaf7957586fce428cfb2ca88b94741eda8b07', revisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4' }));
    workflowTemplateApiMock.publishWorkflowTemplate.mockRejectedValueOnce(new ApiError('validation', 'conflict', 409));
    const user = userEvent.setup();
    renderDesignerPage();
    await user.type(await screen.findByLabelText('流程名称'), ' local');
    await user.click(screen.getByRole('button', { name: /发布版本/ }));
    await user.click(await screen.findByRole('button', { name: /确定发布/ }));

    await screen.findByText(/本地修改已保留/);
    expect(screen.getByLabelText('流程名称')).toHaveValue('Agent onboarding local');
    expect(screen.getByRole('status')).toHaveTextContent('未保存');
    const key = Array.from({length: localStorage.length}, (_, i) => localStorage.key(i))
      .find(value => value?.startsWith('saasforge.workflow-draft:app-1:tenant-1:user-1:APP:agent-onboarding:2:editor:'));
    const stored = window.localStorage.getItem(key!);
    expect(stored).not.toBeNull();
    expect(JSON.parse(stored ?? '{}')).toEqual(expect.objectContaining({ revisionDigest: 'sha256:db77fd01af957221a4989b64b3770a83a3c56068405b9f0e9408feae57fd17e4', document: expect.objectContaining({ flowName: 'Agent onboarding local' }) }));
  });

  it.each([
    ['/platform/workflow-templates?keyword=review&page=3', '/platform/workflow-templates?keyword=review&page=3'],
    ['https://external.example/path', '/platform/workflow-templates'],
    ['/platform/workflow-templates/other', '/platform/workflow-templates']
  ])('returns to the allowed template list path from %s', async (returnTo, expected) => {
    const user = userEvent.setup();
    renderDesignerPage(undefined, returnTo);
    await screen.findByLabelText('流程名称');
    await user.click(screen.getByRole('button', { name: '返回' }));
    expect(await screen.findByTestId('template-list-location')).toHaveTextContent(expected);
  });

  it('publishes current draft after validation passes', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: /发\s*布\s*版\s*本/ }));
    await user.click(await screen.findByRole('button', { name: /确\s*定\s*发\s*布/ }));

    await waitFor(() => expect(workflowTemplateApiMock.validateWorkflowTemplateDraft).toHaveBeenCalled());
    expect(workflowTemplateApiMock.publishWorkflowTemplate).toHaveBeenCalledWith('agent-onboarding', 2,'APP',  { expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64), expectedRevisionDigest: 'sha256:' + 'b'.repeat(64) });
  });


  it('opens published node details in the readonly Coze workspace', async () => {
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(sampleReviewTemplateDetail());
    const user = userEvent.setup();
    renderDesignerPage('/platform/workflow-templates/SAMPLE_REVIEW/versions/1/designer?metadataScope=APP');

    await screen.findByLabelText('流程名称');
    expect(screen.queryByTestId('workflow-properties')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '选择 sample_profile' }));
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute('data-editable', 'false');
    expect(screen.getByText('已配置表单')).toBeVisible();
    expect(screen.queryByRole('button', { name: '选择已有表单' })).not.toBeInTheDocument();
  });

  it('collapses long form field summaries instead of overflowing the property panel', async () => {
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(sampleReviewTemplateDetail());
    const user = userEvent.setup();
    renderDesignerPage('/platform/workflow-templates/SAMPLE_REVIEW/versions/1/designer?metadataScope=APP');

    await screen.findByDisplayValue('示例审核流程');
    await user.click(screen.getByRole('button', { name: /选择 sample_profile/ }));

    const summary = screen.getByText('已配置表单').closest('.workflow-inspector-form-summary');
    expect(summary?.querySelectorAll('li')).toHaveLength(5);
    expect(screen.getByText('预览可查看全部 10 个字段')).toBeInTheDocument();
  });

  it('uses the node-specific inspector and keeps compatibility JSON behind one advanced section', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: '选择 collect' }));

    expect(screen.getByText('表单配置')).toBeInTheDocument();
    expect(screen.getByText('此节点使用专用业务表单，未提供字段预览。')).toBeInTheDocument();
    expect(screen.getByText('高级配置')).toBeInTheDocument();
    expect(screen.queryByLabelText('节点类型')).not.toBeInTheDocument();
  });

  it('loads scoped catalog options for sandbox configuration', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(sandboxTemplateDetail());
    renderDesignerPage();

    await screen.findByDisplayValue('Sandbox flow');
    await user.click(screen.getByRole('button', { name: '选择 sandbox' }));

    expect(screen.getByText('沙箱资源')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '沙箱模板' })).toHaveAttribute('aria-haspopup', 'listbox');
    await user.click(screen.getByRole('combobox', { name: '沙箱模板' }));
    expect(await screen.findByText('Node runtime', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
  });

  it('provides discoverable Agent definition, release and multi-turn session controls', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(agentTemplateDetail());
    agentApiMock.listAgentDefinitions.mockResolvedValue({
      items: [{
        definitionId: '1001',
        metadataScope: 'APP',
        code: 'company-review',
        name: 'Company Review',
        status: 'ACTIVE',
        lastReleaseNo: 1,
        versionNo: '1',
        createdAt: '2026-08-30T00:00:00Z',
        updatedAt: '2026-08-30T00:00:00Z'
      }]
    });
    agentApiMock.getAgentDefinition.mockResolvedValue({
      definition: {},
      releases: [{
        releaseId: '2001',
        definitionId: '1001',
        metadataScope: 'APP',
        releaseNo: 1,
        status: 'ACTIVE',
        content: {},
        capabilityBindings: [],
        skillBindings: [],
        createdAt: '2026-08-30T00:00:00Z',
        versionNo: '1'
      }],
      aliases: []
    });
    renderDesignerPage();

    await screen.findByDisplayValue('Agent flow');
    await user.click(screen.getByRole('button', { name: '选择 agent' }));
    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 定义' }), 'Company Review · company-review · APP');

    await waitFor(() => expect(agentApiMock.getAgentDefinition).toHaveBeenCalledWith('1001'));
    await user.click(await screen.findByRole('combobox', { name: 'Agent 发布版本' }));
    expect(await screen.findByText('Release 1 · 2001', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '会话策略' })).toBeInTheDocument();
    expect(agentApiMock.listAgentCapabilities).toHaveBeenCalledWith({ metadataScope: 'APP', pageSize: 100 });
    expect(agentApiMock.listAgentCapabilities).toHaveBeenCalledWith({ metadataScope: 'TENANT', pageSize: 100 });
  });

  it('keeps Agent creation unavailable until the definition catalog has resolved', async () => {
    let resolveDefinitions: ((value: { items: never[]; nextDefinitionId?: string }) => void) | undefined;
    agentApiMock.listAgentDefinitions.mockReturnValue(new Promise((resolve) => {
      resolveDefinitions = resolve;
    }));
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute(
      'data-agent-unavailable',
      'Agent 资源加载中'
    );

    resolveDefinitions?.({ items: [], nextDefinitionId: undefined });
    await waitFor(() => expect(screen.getByTestId('mock-coze-designer'))
      .not.toHaveAttribute('data-agent-unavailable'));
  });

  it('treats an unavailable Agent feature as optional without misreporting designer resources', async () => {
    const unavailable = new ApiError(
      'validation',
      'agent management feature is not configured',
      422,
      'AGENT_MANAGEMENT_UNAVAILABLE'
    );
    agentApiMock.listAgentDefinitions.mockRejectedValue(unavailable);
    agentApiMock.listAgentCapabilities.mockRejectedValue(unavailable);
    renderDesignerPage();

    expect(await screen.findByText('Agent 能力未启用')).toBeInTheDocument();
    expect(screen.getByText('Agent 节点候选项暂不可用，其他节点仍可正常配置。')).toBeInTheDocument();
    expect(screen.queryByText('配置资源加载失败')).not.toBeInTheDocument();
    expect(screen.queryByText('沙箱与归并器候选项暂不可用，当前草稿不会受影响。')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /重试加载/ })).not.toBeInTheDocument();
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute(
      'data-agent-unavailable',
      'Agent 能力未启用'
    );
  });

  it('treats missing Agent catalog permission as non-retryable and keeps other nodes available', async () => {
    const forbidden = new ApiError('permission', 'missing permission', 403, 'AUTH_FORBIDDEN');
    agentApiMock.listAgentDefinitions.mockRejectedValue(forbidden);
    agentApiMock.listAgentCapabilities.mockRejectedValue(forbidden);
    renderDesignerPage();

    expect(await screen.findByText('无权查看 Agent 配置资源')).toBeInTheDocument();
    expect(screen.getByText('当前账号没有读取 Agent 候选项的权限，其他工作流配置不会受影响。'))
      .toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /重试加载/ })).not.toBeInTheDocument();
    expect(screen.queryByText('设计器资源加载失败')).not.toBeInTheDocument();
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute(
      'data-agent-unavailable',
      '无权查看 Agent 配置'
    );
  });

  it('keeps simultaneous permission notices keyboard reachable without enabling retries', async () => {
    agentApiMock.listAgentCapabilities.mockRejectedValue(
      new ApiError('permission', 'missing permission', 403, 'AUTH_FORBIDDEN')
    );
    renderDesignerPage();
    const appNotice = await screen.findByText('无权查看 App Agent 能力');
    const tenantNotice = await screen.findByText('无权查看租户 Agent 能力');
    const feedback = screen.getByRole('region', { name: '工作流设计器资源提示' });
    expect(feedback).toContainElement(appNotice);
    expect(feedback).toContainElement(tenantNotice);
    expect(feedback).toHaveAttribute('tabindex', '0');
    feedback.focus();
    expect(feedback).toHaveFocus();
    expect(screen.queryByRole('button', { name: /重试加载/ })).not.toBeInTheDocument();
  });

  it('keeps definition, APP capability and TENANT capability outcomes independent', async () => {
    const user = userEvent.setup();
    agentApiMock.listAgentDefinitions
      .mockRejectedValueOnce(new ApiError('network', '网络异常'))
      .mockResolvedValueOnce({ items: [], nextDefinitionId: undefined });
    agentApiMock.listAgentCapabilities.mockImplementation(({ metadataScope }: { metadataScope: 'APP' | 'TENANT' }) => {
      if (metadataScope === 'APP') {
        return Promise.resolve({ items: [], nextCapabilityVersionId: undefined });
      }
      return Promise.reject(new ApiError('permission', 'missing permission', 403, 'AUTH_FORBIDDEN'));
    });
    renderDesignerPage();

    expect(await screen.findByText('Agent 定义加载失败')).toBeInTheDocument();
    expect(screen.getByText('无权查看租户 Agent 能力')).toBeInTheDocument();
    expect(screen.queryByText('App Agent 能力加载失败')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试加载租户 Agent 能力' }))
      .not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试加载 Agent 定义' }));

    await waitFor(() => expect(agentApiMock.listAgentDefinitions).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByText('Agent 定义加载失败')).not.toBeInTheDocument());
    expect(agentApiMock.listAgentCapabilities).toHaveBeenCalledTimes(2);
    expect(workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('设计器资源加载失败')).not.toBeInTheDocument();
    expect(screen.getByText('无权查看租户 Agent 能力')).toBeInTheDocument();
    expect(screen.getByTestId('mock-coze-designer')).not.toHaveAttribute('data-agent-unavailable');
  });

  it('retries only the failed APP capability resource and keeps resolved definitions', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(agentTemplateDetail());
    agentApiMock.listAgentDefinitions.mockResolvedValue({
      items: [{
        definitionId: '1001',
        metadataScope: 'APP',
        code: 'company-review',
        name: 'Company Review',
        status: 'ACTIVE',
        lastReleaseNo: 1,
        versionNo: '1',
        createdAt: '2026-08-30T00:00:00Z',
        updatedAt: '2026-08-30T00:00:00Z'
      }],
      nextDefinitionId: undefined
    });
    let appAttempts = 0;
    agentApiMock.listAgentCapabilities.mockImplementation(({ metadataScope }: { metadataScope: 'APP' | 'TENANT' }) => {
      if (metadataScope === 'APP' && appAttempts++ === 0) {
        return Promise.reject(new ApiError('server', 'service unavailable', 503));
      }
      return Promise.resolve({ items: [], nextCapabilityVersionId: undefined });
    });
    renderDesignerPage();

    await screen.findByDisplayValue('Agent flow');
    await user.click(screen.getByRole('button', { name: '选择 agent' }));
    await user.click(screen.getByRole('combobox', { name: 'Agent 定义' }));
    expect(await screen.findByText('Company Review · company-review · APP', { selector: '.ant-select-item-option-content' }))
      .toBeInTheDocument();
    expect(screen.getByText('App Agent 能力加载失败')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '重试加载 App Agent 能力' }));

    await waitFor(() => expect(screen.queryByText('App Agent 能力加载失败'))
      .not.toBeInTheDocument());
    expect(screen.getByText('Company Review · company-review · APP', { selector: '.ant-select-item-option-content' }))
      .toBeInTheDocument();
    expect(agentApiMock.listAgentDefinitions).toHaveBeenCalledTimes(1);
    expect(agentApiMock.listAgentCapabilities).toHaveBeenCalledTimes(3);
  });

  it('presents designer catalog permission denial as neutral and non-retryable', async () => {
    workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog.mockRejectedValue(
      new ApiError('permission', 'missing permission', 403, 'AUTH_FORBIDDEN')
    );
    renderDesignerPage();

    expect(await screen.findByText('无权查看设计器资源')).toBeInTheDocument();
    expect(screen.getByText('当前账号无权读取沙箱模板、运行配置和归并器候选项。'))
      .toBeInTheDocument();
    expect(screen.queryByText('设计器资源加载失败')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试加载设计器资源' }))
      .not.toBeInTheDocument();
  });

  it('presents authentication failure explicitly without offering a retry', async () => {
    agentApiMock.listAgentDefinitions.mockRejectedValue(
      new ApiError('auth', 'session expired', 401, 'AUTH_SESSION_EXPIRED')
    );
    renderDesignerPage();

    expect(await screen.findByText('Agent 定义需要重新登录')).toBeInTheDocument();
    expect(screen.getByText('登录状态已失效，请重新登录后再加载 Agent 定义。'))
      .toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试加载 Agent 定义' }))
      .not.toBeInTheDocument();
    expect(screen.getByTestId('mock-coze-designer')).toHaveAttribute(
      'data-agent-unavailable',
      '请重新登录后加载 Agent 定义'
    );
  });

  it('keeps a stale response caused by a newer session retryable', async () => {
    agentApiMock.listAgentDefinitions.mockRejectedValue(new StaleAuthSessionError());
    renderDesignerPage();

    expect(await screen.findByText('Agent 定义加载失败')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重试加载 Agent 定义' }))
      .toBeInTheDocument();
    expect(screen.queryByText('Agent 定义需要重新登录')).not.toBeInTheDocument();
  });

  it('treats AGENT_METADATA_NOT_FOUND as retryable outside a release lookup', async () => {
    agentApiMock.listAgentDefinitions.mockRejectedValue(
      new ApiError('validation', 'not found', 404, 'AGENT_METADATA_NOT_FOUND')
    );
    renderDesignerPage();

    expect(await screen.findByText('Agent 定义加载失败')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重试加载 Agent 定义' }))
      .toBeInTheDocument();
    expect(screen.queryByText('Agent 配置资源不可用')).not.toBeInTheDocument();
  });

  it('retries designer resource loading without replacing the edited workflow draft', async () => {
    const user = userEvent.setup();
    workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog
      .mockRejectedValueOnce(new Error('catalog unavailable'))
      .mockResolvedValueOnce({
        sandboxTemplates: [],
        sandboxProfiles: [],
        sandboxProviderRoutes: [],
        loopReducerKeys: [], nodeCapabilities: [], toolCapabilities: []
      });
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: '模拟编辑流程' }));
    expect(await screen.findByText('设计器资源加载失败')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试加载设计器资源' }));

    await waitFor(() => expect(workflowDesignerCatalogApiMock.getWorkflowDesignerCatalog).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByText('设计器资源加载失败')).not.toBeInTheDocument());
    expect(agentApiMock.listAgentDefinitions).toHaveBeenCalledTimes(1);
    expect(agentApiMock.listAgentCapabilities).toHaveBeenCalledTimes(2);
    expect(screen.getByDisplayValue('Agent onboarding edited')).toBeInTheDocument();
  });

  it('keeps Agent release loading failures local to the selected Agent and retries them', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(agentTemplateDetail());
    agentApiMock.listAgentDefinitions.mockResolvedValue({
      items: [{
        definitionId: '1001',
        metadataScope: 'APP',
        code: 'company-review',
        name: 'Company Review',
        status: 'ACTIVE',
        lastReleaseNo: 1,
        versionNo: '1',
        createdAt: '2026-08-30T00:00:00Z',
        updatedAt: '2026-08-30T00:00:00Z'
      }]
    });
    agentApiMock.getAgentDefinition
      .mockRejectedValueOnce(new ApiError('network', '网络异常'))
      .mockResolvedValueOnce({ definition: {}, releases: [], aliases: [] });
    renderDesignerPage();

    await screen.findByDisplayValue('Agent flow');
    await user.click(screen.getByRole('button', { name: '选择 agent' }));
    await screen.findByRole('combobox', { name: 'Agent 定义' });
    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 定义' }), 'Company Review · company-review · APP');

    expect(await screen.findByText('Agent 发布版本加载失败')).toBeInTheDocument();
    expect(screen.queryByText('Agent 配置资源加载失败')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试加载发布版本' }));

    await waitFor(() => expect(agentApiMock.getAgentDefinition).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByText('Agent 发布版本加载失败')).not.toBeInTheDocument());
    expect(screen.getByText('Company Review · company-review · APP', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
  });

  it('ignores an older Agent release response after loading another template', async () => {
    const user = userEvent.setup();
    const firstTemplate = agentTemplateDetail();
    const secondTemplate = {
      ...agentTemplateDetail(),
      flowCode: 'second-agent-flow',
      flowName: 'Second Agent flow',
      version: 3
    };
    workflowTemplateApiMock.getWorkflowTemplate
      .mockResolvedValueOnce(firstTemplate)
      .mockResolvedValueOnce(secondTemplate);
    agentApiMock.listAgentDefinitions.mockResolvedValue({
      items: [{
        definitionId: '1001',
        metadataScope: 'APP',
        code: 'company-review',
        name: 'Company Review',
        status: 'ACTIVE',
        lastReleaseNo: 2,
        versionNo: '1',
        createdAt: '2026-08-30T00:00:00Z',
        updatedAt: '2026-08-30T00:00:00Z'
      }]
    });
    let resolveFirst: ((value: AgentDefinitionDetail) => void) | undefined;
    let resolveSecond: ((value: AgentDefinitionDetail) => void) | undefined;
    agentApiMock.getAgentDefinition
      .mockImplementationOnce(() => new Promise<AgentDefinitionDetail>((resolve) => {
        resolveFirst = resolve;
      }))
      .mockImplementationOnce(() => new Promise<AgentDefinitionDetail>((resolve) => {
        resolveSecond = resolve;
      }));
    renderNavigableDesignerPage();

    await screen.findByDisplayValue('Agent flow');
    await user.click(screen.getByRole('button', { name: '选择 agent' }));
    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 定义' }), 'Company Review · company-review · APP');
    await waitFor(() => expect(agentApiMock.getAgentDefinition).toHaveBeenCalledTimes(1));

    await user.click(screen.getByRole('button', { name: '切换模板' }));
    await screen.findByDisplayValue('Second Agent flow');
    await user.click(screen.getByRole('button', { name: '选择 agent' }));
    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 定义' }), 'Company Review · company-review · APP');
    await waitFor(() => expect(agentApiMock.getAgentDefinition).toHaveBeenCalledTimes(2));

    await act(async () => {
      resolveSecond?.(agentDefinitionDetail('new-release', 2));
    });
    await user.click(await screen.findByRole('combobox', { name: 'Agent 发布版本' }));
    expect(await screen.findByText('Release 2 · new-release', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();

    await act(async () => {
      resolveFirst?.(agentDefinitionDetail('old-release', 1));
    });
    expect(screen.getByText('Release 2 · new-release', { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'Release 1 · old-release' })).not.toBeInTheDocument();
  });

  it('treats a missing selected Agent release as non-retryable without clearing the selection', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(agentTemplateDetail());
    agentApiMock.listAgentDefinitions.mockResolvedValue({
      items: [{
        definitionId: '1001',
        metadataScope: 'APP',
        code: 'company-review',
        name: 'Company Review',
        status: 'ACTIVE',
        lastReleaseNo: 1,
        versionNo: '1',
        createdAt: '2026-08-30T00:00:00Z',
        updatedAt: '2026-08-30T00:00:00Z'
      }]
    });
    agentApiMock.getAgentDefinition.mockRejectedValue(
      new ApiError('validation', 'not found', 404, 'AGENT_METADATA_NOT_FOUND')
    );
    renderDesignerPage();

    await screen.findByDisplayValue('Agent flow');
    await user.click(screen.getByRole('button', { name: '选择 agent' }));
    await screen.findByRole('combobox', { name: 'Agent 定义' });
    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 定义' }), 'Company Review · company-review · APP');

    expect(await screen.findByText('Agent 发布版本不可用')).toBeInTheDocument();
    expect(screen.getByText('所选 Agent 定义不存在或当前账号不可见，节点中的原配置已保留。'))
      .toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试加载发布版本' }))
      .not.toBeInTheDocument();
    expect(screen.getByText('Company Review · company-review · APP', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
  });

  it('confirms and removes connected edges when deleting a dynamic output port', async () => {
    const user = userEvent.setup();
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(forkTemplateDetail());
    workflowTemplateApiMock.updateWorkflowTemplateDraft.mockImplementation(async (_flowCode, _version, draft) => ({
      ...forkTemplateDetail(),
      ...draft,
      status: 'DRAFT'
    }));
    renderDesignerPage();

    await screen.findByDisplayValue('Fork flow');
    await user.click(screen.getByRole('button', { name: '选择 fork' }));
    await user.click(screen.getByRole('button', { name: '删除分支 分支 1' }));
    expect(await screen.findByText(/该端口连接了 1 条边/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '确认删除' }));
    await user.click(screen.getByRole('button', { name: /保\s*存\s*草\s*稿/ }));

    await waitFor(() => expect(workflowTemplateApiMock.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'agent-onboarding',
      2,
      expect.objectContaining({
        nodes: expect.arrayContaining([
          expect.objectContaining({
            nodeKey: 'fork',
            extension: expect.objectContaining({
              ports: expect.not.arrayContaining([expect.objectContaining({ portKey: 'branch-1' })])
            })
          })
        ]),
        graphDefinition: expect.objectContaining({
          edges: expect.not.arrayContaining([expect.objectContaining({ edgeKey: 'fork-branch-1-end' })])
        })
      })
    ));
  });

  it('keeps edge JSON configuration in a collapsible section', async () => {
    const user = userEvent.setup();
    renderDesignerPage();

    await screen.findByDisplayValue('Agent onboarding');
    await user.click(screen.getByRole('button', { name: '选择边 start-success-collect' }));

    const summary = screen.getByText('高级配置');
    expect(summary.closest('details')).not.toHaveAttribute('open');
    await user.click(summary);
    expect(screen.getByLabelText('输入映射 JSON')).toBeInTheDocument();
  });
});

function renderDesignerPage(
  initialPath = '/platform/workflow-templates/agent-onboarding/versions/2/designer?metadataScope=APP',
  returnTo?: string
) {
  render(
    <AntdApp>
      <MemoryRouter initialEntries={[{ pathname: initialPath.split('?')[0], search: initialPath.includes('?') ? `?${initialPath.split('?')[1]}` : '', state: { returnTo } }]}>
        <Routes>
          <Route path="/platform/workflow-templates" element={<TemplateListLocation />} />
          <Route
            path="/platform/workflow-templates/:flowCode/versions/:version/designer"
            element={<WorkflowTemplateDesignerPage />}
          />
        </Routes>
      </MemoryRouter>
    </AntdApp>
  );
}

function TemplateListLocation() {
  const location = useLocation();
  return <div data-testid="template-list-location">{location.pathname}{location.search}</div>;
}

function renderNavigableDesignerPage() {
  render(
    <AntdApp>
      <MemoryRouter initialEntries={['/platform/workflow-templates/agent-onboarding/versions/2/designer?metadataScope=APP']}>
        <DesignerRouteHarness />
      </MemoryRouter>
    </AntdApp>
  );
}

function DesignerRouteHarness() {
  const navigate = useNavigate();
  return (
    <>
      <button
        type="button"
        onClick={() => navigate('/platform/workflow-templates/second-agent-flow/versions/3/designer?metadataScope=APP')}
      >
        切换模板
      </button>
      <Routes>
        <Route
          path="/platform/workflow-templates/:flowCode/versions/:version/designer"
          element={<WorkflowTemplateDesignerPage />}
        />
      </Routes>
    </>
  );
}

function agentDefinitionDetail(releaseId: string, releaseNo: number): AgentDefinitionDetail {
  return {
    definition: {} as AgentDefinitionDetail['definition'],
    releases: [{
      releaseId,
      definitionId: '1001',
      metadataScope: 'APP',
      releaseNo,
      status: 'ACTIVE',
      content: {} as AgentDefinitionDetail['releases'][number]['content'],
      capabilityBindings: [],
      skillBindings: [],
      createdAt: '2026-08-30T00:00:00Z',
      versionNo: '1'
    }],
    aliases: []
  };
}

function templateDetail(overrides: Record<string, unknown> = {}) {
  return {
    authoringDigest: 'sha256:' + 'a'.repeat(64), revisionDigest: 'sha256:' + 'b'.repeat(64),
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 2,
    status: 'DRAFT',
    nodes: [
      {
        nodeKey: 'start',
        nodeType: 'START',
        nodeName: 'Start',
        ownerType: 'PLATFORM',
        viewCode: 'start',
        sortNo: 10,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [{ portKey: 'success', label: 'success', direction: 'output' }]
        }
      },
      {
        nodeKey: 'collect',
        nodeType: 'FORM',
        nodeName: 'Collect form',
        ownerType: 'CUSTOMER',
        viewCode: 'collect',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'success', label: 'success', direction: 'output' }
          ]
        }
      },
      {
        nodeKey: 'end',
        nodeType: 'END',
        nodeName: 'End',
        ownerType: 'PLATFORM',
        viewCode: 'end',
        sortNo: 30,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [{ portKey: 'in', label: 'in', direction: 'input' }]
        }
      }
    ],
    graphDefinition: {
      edges: [
        {
          edgeKey: 'start-success-collect',
          sourceNodeKey: 'start',
          sourcePort: 'success',
          targetNodeKey: 'collect',
          inputMapping: {}
        },
        {
          edgeKey: 'collect-success-end',
          sourceNodeKey: 'collect',
          sourcePort: 'success',
          targetNodeKey: 'end',
          inputMapping: {}
        }
      ],
      limits: {},
      designerPayload: {
        nodes: {
          start: { x: 80, y: 120, width: 180, height: 72 },
          collect: { x: 360, y: 120, width: 180, height: 72 },
          end: { x: 640, y: 120, width: 180, height: 72 }
        }
      }
    },
    ...overrides
  };
}

function sampleReviewTemplateDetail() {
  return {
    flowCode: 'SAMPLE_REVIEW',
    flowName: '示例审核流程',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'PUBLISHED',
    nodes: [
      {
        nodeKey: 'sample_profile',
        nodeType: 'FORM',
        nodeName: '提交对象资料',
        ownerType: 'CUSTOMER',
        viewCode: 'miniapp.sampleReview.profileForm',
        sortNo: 10,
        required: true,
        nextRules: { mode: 'sequence' },
        actionSchema: { actions: ['save_draft', 'submit'] },
        config: {
          customerVisible: true,
          form: {
            formCode: 'sample_review',
            schemaVersion: 3,
            fields: [
              {
                key: 'objectNameZh',
                type: 'TEXT',
                storage: 'CORE',
                label: '对象名称（中文）',
                required: false,
                sensitivity: 'NORMAL'
              },
              {
                key: 'objectNameEn',
                type: 'TEXT',
                storage: 'CORE',
                label: '对象名称（英文）',
                required: false,
                sensitivity: 'NORMAL'
              },
              {
                key: 'locationMode',
                type: 'SELECT',
                storage: 'CORE',
                label: '地址模式',
                required: true,
                sensitivity: 'NORMAL'
              },
              {
                key: 'categoryCode',
                type: 'TEXT',
                storage: 'CORE',
                label: '对象分类',
                required: false,
                sensitivity: 'NORMAL'
              },
              {
                key: 'estimatedAmount',
                type: 'AMOUNT',
                storage: 'CORE',
                label: '预计金额',
                required: true,
                sensitivity: 'NORMAL'
              },
              {
                key: 'participantCount',
                type: 'NUMBER',
                storage: 'CORE',
                label: '参与人数',
                required: true,
                sensitivity: 'NORMAL'
              },
              {
                key: 'reviewerCount',
                type: 'NUMBER',
                storage: 'CORE',
                label: '审核人数',
                required: true,
                sensitivity: 'NORMAL'
              },
              {
                key: 'serviceProvider',
                type: 'SELECT',
                storage: 'CORE',
                label: '服务方安排',
                required: true,
                sensitivity: 'NORMAL'
              },
              {
                key: 'signatoryContactEmail',
                type: 'EMAIL',
                storage: 'CORE',
                label: '签署联系人邮箱',
                required: true,
                sensitivity: 'NORMAL'
              },
              {
                key: 'expectedCompletionDate',
                type: 'DATE',
                storage: 'CORE',
                label: '预计完成日期',
                required: false,
                sensitivity: 'NORMAL'
              }
            ]
          }
        },
        extension: { bizType: 'sample_review_profile' }
      },
      {
        nodeKey: 'platform_review',
        nodeType: 'FORM',
        nodeName: '人工预审',
        ownerType: 'PLATFORM',
        viewCode: 'admin.sampleReview.review',
        sortNo: 40,
        required: true,
        nextRules: { mode: 'sequence' },
        actionSchema: { actions: [] },
        config: { customerVisible: true },
        extension: {}
      },
      {
        nodeKey: 'external_review',
        nodeType: 'FORM',
        nodeName: '提交外部复核',
        ownerType: 'PLATFORM',
        viewCode: 'admin.sampleReview.filing',
        sortNo: 50,
        required: true,
        nextRules: { mode: 'sequence' },
        actionSchema: { actions: [] },
        config: { customerVisible: true },
        extension: {}
      }
    ],
    graphDefinition: {
      edges: [],
      limits: {},
      designerPayload: {}
    }
  };
}

function sandboxTemplateDetail() {
  const detail = templateDetail({ flowName: 'Sandbox flow' });
  return {
    ...detail,
    nodes: [
      ...detail.nodes,
      {
        nodeKey: 'sandbox',
        nodeType: 'SANDBOX',
        nodeName: 'Run sandbox',
        ownerType: 'PLATFORM',
        viewCode: 'sandbox',
        sortNo: 25,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'success', label: 'success', direction: 'output' }
          ]
        }
      }
    ]
  };
}

function forkTemplateDetail() {
  return {
    ...templateDetail({ flowName: 'Fork flow' }),
    nodes: [
      templateDetail().nodes[0],
      {
        nodeKey: 'fork',
        nodeType: 'FORK',
        nodeName: 'Fork',
        ownerType: 'PLATFORM',
        viewCode: 'fork',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {
          branches: [
            { portKey: 'branch-1', label: '分支 1' },
            { portKey: 'branch-2', label: '分支 2' }
          ]
        },
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'branch-1', label: '分支 1', direction: 'output' },
            { portKey: 'branch-2', label: '分支 2', direction: 'output' }
          ]
        }
      },
      templateDetail().nodes[2]
    ],
    graphDefinition: {
      edges: [
        {
          edgeKey: 'start-success-fork',
          sourceNodeKey: 'start',
          sourcePort: 'success',
          targetNodeKey: 'fork',
          inputMapping: {}
        },
        {
          edgeKey: 'fork-branch-1-end',
          sourceNodeKey: 'fork',
          sourcePort: 'branch-1',
          targetNodeKey: 'end',
          inputMapping: {}
        }
      ],
      limits: {},
      designerPayload: {}
    }
  };
}

function agentTemplateDetail() {
  const detail = templateDetail({ flowName: 'Agent flow' });
  return {
    ...detail,
    nodes: [
      ...detail.nodes,
      {
        nodeKey: 'agent',
        nodeType: 'AGENT',
        nodeName: 'Run agent',
        ownerType: 'PLATFORM',
        viewCode: 'agent',
        sortNo: 25,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {
          dataClassification: 'INTERNAL',
          deadlineSeconds: 3600,
          retentionSeconds: 604800
        },
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'success', label: 'success', direction: 'output' }
          ]
        }
      }
    ]
  };
}
