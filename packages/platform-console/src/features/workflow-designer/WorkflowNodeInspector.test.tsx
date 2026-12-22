import { selectWorkflowOption } from './workflowSelectTestUtils';
import { useState } from 'react';
import userEvent from '@testing-library/user-event';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import { WorkflowNodeInspector } from './WorkflowNodeInspector';
import type { WorkflowDesignerDocument, WorkflowDesignerNode } from './workflowDesignerModel';
import {
  getWorkflowNodeDefinition,
  getWorkflowNodeDescriptor
} from './workflowNodeRegistry';

const inspectorCases: Array<[WorkflowNodeType, string]> = [
  ['START', '输入说明'],
  ['END', '输出方式'],
  ['FORM', '选择已有表单'],
  ['CONDITION', '添加判断规则'],
  ['FORK', '并行分支'],
  ['JOIN', '汇聚模式'],
  ['LOOP', '最大迭代次数'],
  ['WAIT', '等待方式'],
  ['APPROVAL', '审批模式'],
  ['TOOL', '能力编码'],
  ['AGENT', 'Agent 定义'],
  ['SANDBOX', '沙箱模板'],
  ['SUB_WORKFLOW', '运行时暂未支持']
];

describe('WorkflowNodeInspector', () => {
  afterEach(cleanup);

  it('displays and edits an application responsibility code without changing its meaning', async () => {
    const onChange = vi.fn();
    render(<WorkflowNodeInspector node={{ ...node('FORM'), ownerType: 'APP_REVIEWER' }} editable onChange={onChange} />);
    expect(screen.getByRole('combobox', { name: '执行主体' })).toHaveValue('APP_REVIEWER');
    fireEvent.change(screen.getByRole('combobox', { name: '执行主体' }), { target: { value: 'APP_OPERATOR' } });
    expect(onChange).toHaveBeenLastCalledWith({ ownerType: 'APP_OPERATOR' });
  });

  it('keeps an invalid responsibility edit as a pending draft instead of saving or normalizing it', async () => {
    const onChange = vi.fn();
    const onFieldDraftChange = vi.fn();
    render(<WorkflowNodeInspector node={node('FORM')} editable onChange={onChange} onFieldDraftChange={onFieldDraftChange} />);
    fireEvent.change(screen.getByRole('combobox', { name: '执行主体' }), { target: { value: 'app reviewer' } });
    expect(onChange).not.toHaveBeenCalled();
    expect(onFieldDraftChange).toHaveBeenLastCalledWith('ownerType', {
      raw: 'app reviewer', error: '责任代码须以大写字母开头，仅含大写字母、数字或下划线，长度不超过 30'
    });
    expect(screen.getByRole('alert')).toHaveTextContent('责任代码须以大写字母开头');
  });

  it('registers invalid JSON with the page and restores each node draft independently', async () => {
    const onFieldDraftChange = vi.fn();
    const first = { ...node('FORM'), nodeKey: 'first' };
    const { rerender } = render(<WorkflowNodeInspector node={first} editable onChange={vi.fn()} onFieldDraftChange={onFieldDraftChange} />);
    fireEvent.change(screen.getByLabelText('节点配置 JSON'), { target: { value: '{unfinished' } });
    expect(onFieldDraftChange).toHaveBeenLastCalledWith('config', expect.objectContaining({ raw: '{unfinished', error: expect.any(String) }));
    rerender(<WorkflowNodeInspector node={{ ...first, nodeKey: 'second' }} editable onChange={vi.fn()} />);
    expect(screen.getByLabelText('节点配置 JSON')).toHaveValue(JSON.stringify(first.config, null, 2));
    rerender(<WorkflowNodeInspector node={first} editable onChange={vi.fn()} fieldDrafts={{ config: { raw: '{unfinished', error: 'JSON 格式不正确' } }} />);
    expect(screen.getByLabelText('节点配置 JSON')).toHaveValue('{unfinished');
  });

  it('registers unapplied start fields before the page can save', async () => {
    const onFieldDraftChange = vi.fn();
    render(<WorkflowNodeInspector node={node('START')} editable onChange={vi.fn()} onFieldDraftChange={onFieldDraftChange} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '启动输入模式' }), '声明输入字段');
    fireEvent.click(screen.getByRole('button', { name: '添加输入字段' }));
    expect(onFieldDraftChange).toHaveBeenLastCalledWith('startInput', expect.objectContaining({ error: expect.any(String) }));
  });

  it('does not expose a mandatory execution switch for conditional graph paths or overwrite its legacy value', async () => {
    const onChange = vi.fn();
    render(<WorkflowNodeInspector node={{ ...node('CONDITION'), required: false }} editable onChange={onChange} />);
    expect(screen.queryByRole('checkbox', { name: '必须执行' })).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('节点名称'), { target: { value: '判断客户类型' } });
    expect(onChange).toHaveBeenCalledWith({ nodeName: '判断客户类型' });
  });


  it('edits an approval duration in hours while keeping seconds in the saved configuration', async () => {
    const onChange = vi.fn();
    render(<WorkflowNodeInspector node={{ ...node('APPROVAL'), config: { deadline: { mode: 'RELATIVE', seconds: 86400 } } }} editable onChange={onChange} />);
    expect(screen.getByLabelText('审批期限')).toHaveValue('1');
    await selectWorkflowOption(screen.getByRole('combobox', { name: '审批期限单位' }), '小时');
    expect(screen.getByLabelText('审批期限')).toHaveValue('24');
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('审批期限'), { target: { value: '2' } });
    expect(onChange).toHaveBeenCalledWith({ config: { deadline: { mode: 'RELATIVE', seconds: 7200 } } });
  });

  it('accepts decimal hours exactly and retains the configured duration during an invalid edit', async () => {
    const onChange = vi.fn();
    render(<WorkflowNodeInspector node={{ ...node('APPROVAL'), config: { deadline: { mode: 'RELATIVE', seconds: 3600 } } }} editable onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('审批期限'), { target: { value: '0.07' } });
    expect(onChange).toHaveBeenLastCalledWith({ config: { deadline: { mode: 'RELATIVE', seconds: 252 } } });
    onChange.mockClear();
    fireEvent.change(screen.getByLabelText('审批期限'), { target: { value: '0.0001' } });
    expect(onChange).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('请输入可换算为整数秒的正数');
  });

  it('does not carry an unfinished duration edit into another node with the same configured value', async () => {
    const first = { ...node('APPROVAL'), nodeKey: 'first', config: { deadline: { mode: 'RELATIVE', seconds: 3600 } } };
    const { rerender } = render(<WorkflowNodeInspector node={first} editable onChange={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('审批期限'), { target: { value: '0.0001' } });
    expect(screen.getByRole('alert')).toBeInTheDocument();
    rerender(<WorkflowNodeInspector node={{ ...first, nodeKey: 'second' }} editable onChange={vi.fn()} />);
    expect(screen.getByLabelText('审批期限')).toHaveValue('1');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('previews all form fields without requiring a component path to understand the node', async () => {
    const formNode = { ...node('FORM'), viewCode: 'business.contact.view', config: { form: {
      formCode: 'contact', schemaVersion: 2, fields: Array.from({ length: 6 }, (_, index) => ({
        key: `field${index}`, type: 'STRING', storage: 'CORE', label: `联系字段 ${index + 1}`, required: index === 0
      }))
    } } };
    render(<WorkflowNodeInspector node={formNode} editable onChange={vi.fn()} />);
    expect(screen.getByRole('button', { name: '选择已有表单' })).toBeEnabled();
    expect(screen.queryByRole('textbox', { name: '视图组件' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '预览表单' }));
    expect(screen.getByRole('dialog', { name: '表单字段预览' })).toBeInTheDocument();
    expect(screen.getByLabelText('联系字段 6')).toBeDisabled();
  });

  it.each(inspectorCases)('renders %s specific semantics', (nodeType, fieldLabel) => {
    render(
      <WorkflowNodeInspector
        node={node(nodeType)}
        editable
        onChange={vi.fn()}
      />
    );

    expect(screen.getByText(fieldLabel)).toBeInTheDocument();
  });

  it('assigns every persisted node type a distinct inspector component', async () => {
    const inspectors = inspectorCases.map(([nodeType]) => (
      getWorkflowNodeDescriptor(nodeType).Inspector
    ));

    expect(new Set(inspectors).size).toBe(inspectorCases.length);
  });

  it('removes an inactive approval threshold when changing mode', async () => {
    const onChange = vi.fn();
    const approval = { ...node('APPROVAL'), config: {
      policy: { mode: 'APPROVE_QUORUM', requiredApprovals: 2 },
      assigneePolicy: { userIds: ['1', '2'] }, deadline: { mode: 'RELATIVE', seconds: 86400 }
    } };
    render(<WorkflowNodeInspector node={approval} editable onChange={onChange} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '审批模式' }), '全部同意' );
    expect(onChange).toHaveBeenLastCalledWith({ config: { ...approval.config, policy: { mode: 'ALL_APPROVE' } } });
  });

  it('delegates dynamic port removal so the page can confirm affected edges', async () => {
    const onRemovePort = vi.fn();
    render(
      <WorkflowNodeInspector
        node={node('FORK')}
        editable
        onChange={vi.fn()}
        onRemovePort={onRemovePort}
      />
    );

    fireEvent.click(screen.getByRole('button', { name: '删除分支 分支 1' }));

    expect(onRemovePort).toHaveBeenCalledWith('branch-1');
  });

  it('writes the backend-supported COLLECT strategy when retaining all loop results', async () => {
    const onChange = vi.fn();
    render(<WorkflowNodeInspector node={node('LOOP')} editable onChange={onChange} />);

    await selectWorkflowOption(screen.getByRole('combobox', { name: '输出策略' }), '保留全部结果');

    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      config: expect.objectContaining({ outputStrategy: 'COLLECT' })
    }));
  });

  it('does not expose trusted execution identity as editable node configuration', async () => {
    const onChange = vi.fn();
    const legacyTool = {
      ...node('TOOL'),
      config: {
        ...node('TOOL').config,
        principalId: 'untrusted-user',
        principal_id: 'untrusted-user-snake',
        sessionId: 'untrusted-session',
        permissionCodes: ['untrusted:permission'],
        tenantId: 'untrusted-tenant',
        source_app_id: 'untrusted-app',
        appCode: 'untrusted-code',
        trace_id: 'untrusted-trace'
      }
    };
    const { rerender } = render(
      <WorkflowNodeInspector node={legacyTool} editable onChange={onChange} />
    );

    expect(screen.queryByText(/主体 ID|会话 ID|角色编码|权限编码/)).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('能力编码'), { target: { value: 'customer.lookup' } });
    const changedConfig = onChange.mock.calls.at(-1)?.[0]?.config as Record<string, unknown>;
    expect(changedConfig).not.toHaveProperty('principalId');
    expect(changedConfig).not.toHaveProperty('principal_id');
    expect(changedConfig).not.toHaveProperty('sessionId');
    expect(changedConfig).not.toHaveProperty('permissionCodes');
    expect(changedConfig).not.toHaveProperty('tenantId');
    expect(changedConfig).not.toHaveProperty('source_app_id');
    expect(changedConfig).not.toHaveProperty('appCode');
    expect(changedConfig).not.toHaveProperty('trace_id');

    rerender(<WorkflowNodeInspector node={node('AGENT')} editable onChange={vi.fn()} />);
    expect(screen.queryByText(/主体 ID|会话 ID|角色摘要|权限摘要/)).not.toBeInTheDocument();
  });

  it('selects an active Agent definition and published release without editing raw IDs', async () => {
    const onChange = vi.fn();
    const catalog = inspectorCatalog();
    const { rerender } = render(
      <WorkflowNodeInspector node={node('AGENT')} editable catalog={catalog} onChange={onChange} />
    );

    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 定义' }), 'Company Review · company-review · APP');
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      config: expect.objectContaining({ agentDefinitionId: '1001' })
    }));

    const selected = {
      ...node('AGENT'),
      config: { ...node('AGENT').config, agentDefinitionId: '1001' }
    };
    rerender(<WorkflowNodeInspector node={selected} editable catalog={catalog} onChange={onChange} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: 'Agent 发布版本' }), 'Release 1 · 2001');
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      config: expect.objectContaining({ agentDefinitionId: '1001', agentReleaseId: '2001' })
    }));
  });

  it('makes Agent multi-turn continuity an explicit session strategy', async () => {
    const onChange = vi.fn();
    const { rerender } = render(
      <WorkflowNodeInspector node={node('AGENT')} editable onChange={onChange} />
    );

    await selectWorkflowOption(screen.getByRole('combobox', { name: '会话策略' }), '继续指定的 Agent 会话');
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      config: expect.objectContaining({ threadStrategy: 'EXISTING' })
    }));

    const continuous = {
      ...node('AGENT'),
      config: { ...node('AGENT').config, threadStrategy: 'EXISTING' }
    };
    rerender(<WorkflowNodeInspector node={continuous} editable onChange={onChange} />);
    expect(screen.getByLabelText('连续会话 ID')).toBeInTheDocument();
  });

  it('selects a scoped tool capability as one stable code-version pair', async () => {
    const onChange = vi.fn();
    render(
      <WorkflowNodeInspector
        node={node('TOOL')}
        editable
        catalog={inspectorCatalog()}
        onChange={onChange}
      />
    );

    await selectWorkflowOption(screen.getByRole('combobox', { name: '工具能力' }), /customer\.lookup · v3/);
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      config: expect.objectContaining({ capabilityCode: 'customer.lookup', capabilityVersion: 3 })
    }));
  });

  it('keeps line separators while typing multiple approval users', async () => {
    function Editor() {
      const [current, setCurrent] = useState({ ...node('APPROVAL'), config: { ...node('APPROVAL').config, assigneePolicy: { userIds: [] } } });
      return <WorkflowNodeInspector node={current} editable onChange={patch => setCurrent(value => ({ ...value, ...patch }) as typeof current)} />;
    }
    render(<Editor />);
    await userEvent.setup().type(screen.getByLabelText('审批用户 ID'), '1001{Enter}1002');
    expect(screen.getByLabelText('审批用户 ID')).toHaveValue('1001\n1002');
    expect(screen.getByText('共 2 位审批人')).toBeInTheDocument();
  });

  it('can explicitly return a nullable constant without turning it into an empty string', async () => {
    const onChange = vi.fn();
    render(<WorkflowNodeInspector node={{ ...node('END'), config: { end: { mode: 'CUSTOM', fields: [
      { name: 'result', type: 'STRING', nullable: true, source: 'CONSTANT', value: '' }
    ] } } }} editable onChange={onChange} />);
    fireEvent.click(screen.getByLabelText('输出 1 使用空值'));
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({ config: { end: { mode: 'CUSTOM', fields: [
      expect.objectContaining({ nullable: true, value: null })
    ] } } }));
  });

  it('persists the selected sandbox metadataScope, code and version together', async () => {
    const onChange = vi.fn();
    render(
      <WorkflowNodeInspector
        node={node('SANDBOX')}
        editable
        catalog={inspectorCatalog()}
        onChange={onChange}
      />
    );

    await selectWorkflowOption(screen.getByRole('combobox', { name: '沙箱模板' }), 'Node runtime · v2 · GLOBAL');
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      config: expect.objectContaining({
        sandbox: expect.objectContaining({
          template: { metadataScope: 'GLOBAL', code: 'node-runtime', version: 2 }
        })
      })
    }));
  });

  it('disables governed tools requiring approval and uses the workflow catalog without Agent permissions', async () => {
    render(<WorkflowNodeInspector node={node('TOOL')} editable onChange={vi.fn()} catalog={{
      ...inspectorCatalog(), agentCapabilities: [],
      toolCapabilities: [
        { capabilityCode: 'lookup', capabilityVersion: 1, available: true },
        { capabilityCode: 'transfer', capabilityVersion: 2, available: false,
          unavailableReason: 'WORKFLOW_TOOL_APPROVAL_UNAVAILABLE' }
      ]
    }} />);
    await userEvent.click(screen.getByRole('combobox', { name: '工具能力' }));
    expect((await screen.findByText(/lookup · v1/, { selector: '.ant-select-item-option-content' })).parentElement).not.toHaveClass('ant-select-item-option-disabled');
    expect(screen.getByText(/transfer · v2.*审批/, { selector: '.ant-select-item-option-content' }).parentElement).toHaveClass('ant-select-item-option-disabled');
    expect(screen.queryByLabelText('审批有效期')).not.toBeInTheDocument();
  });

  it.each([false, true])('shows the effective tenant override regardless of catalog order (%s)', (tenantFirst) => {
    const catalog = inspectorCatalog();
    const app = catalog.agentCapabilities[0];
    const tenant = { ...app, metadataScope: 'TENANT' as const, capabilityVersionId: '3002' };
    render(<WorkflowNodeInspector
      node={{ ...node('TOOL'), config: { capabilityCode: app.capabilityCode, capabilityVersion: app.capabilityVersion } }}
      editable catalog={{ ...catalog, agentCapabilities: tenantFirst ? [tenant, app] : [app, tenant] }}
      onChange={vi.fn()}
    />);
    expect(screen.getByText('customer.lookup · v3 · TENANT')).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'customer.lookup · v3 · APP' })).not.toBeInTheDocument();
  });

  it('does not offer an App fallback when its tenant override is retired', async () => {
    const catalog = inspectorCatalog();
    const app = catalog.agentCapabilities[0];
    render(<WorkflowNodeInspector node={node('TOOL')} editable catalog={{ ...catalog,
      agentCapabilities: [app, { ...app, metadataScope: 'TENANT', capabilityVersionId: '3002', status: 'RETIRED' }]
    }} onChange={vi.fn()} />);
    expect(screen.queryByRole('option', { name: 'customer.lookup · v3 · APP' })).not.toBeInTheDocument();
  });
});

function inspectorCatalog() {
  return {
    sandboxTemplates: [
      { metadataScope: 'GLOBAL' as const, code: 'node-runtime', version: 2, displayName: 'Node runtime · v2 · GLOBAL' }
    ],
    sandboxProfiles: [],
    sandboxProviderRoutes: [],
    loopReducerKeys: [], nodeCapabilities: [], toolCapabilities: [],
    agentDefinitions: [
      {
        definitionId: '1001',
        metadataScope: 'APP' as const,
        code: 'company-review',
        name: 'Company Review',
        status: 'ACTIVE' as const,
        lastReleaseNo: 1,
        studioAvailable: true,
        previewAvailable: false,
        versionNo: '1',
        createdAt: '2026-08-30T00:00:00Z',
        updatedAt: '2026-08-30T00:00:00Z'
      }
    ],
    agentReleasesByDefinitionId: {
      '1001': [
        {
          releaseId: '2001',
          definitionId: '1001',
          metadataScope: 'APP' as const,
          releaseNo: 1,
          status: 'ACTIVE' as const,
          content: {} as never,
          capabilityBindings: [],
          skillBindings: [],
          createdAt: '2026-08-30T00:00:00Z',
          versionNo: '1'
        }
      ]
    },
    agentCapabilities: [
      {
        capabilityVersionId: '3001',
        metadataScope: 'APP' as const,
        capabilityCode: 'customer.lookup',
        capabilityVersion: 3,
        executionTarget: 'LOCAL_TRUSTED' as const,
        status: 'ACTIVE' as const,
        dataClassification: 'INTERNAL' as const,
        requiredPermissions: [],
        allowedPrincipalTypes: ['SYS_USER' as const],
        allowedAuthenticationMethods: ['BEARER' as const],
        audiences: [],
        riskLevel: 'READ_ONLY' as const,
        minimumApprovalMode: 'NONE' as const,
        idempotencyMode: 'IDEMPOTENT' as const,
        timeoutMillis: '1000',
        maxInputBytes: '1024',
        maxOutputBytes: '1024'
      }
    ]
  };
}

function node(nodeType: WorkflowNodeType): WorkflowDesignerNode {
  return getWorkflowNodeDefinition(nodeType).createNode(emptyDocument(), { x: 40, y: 60 });
}

function emptyDocument(): WorkflowDesignerDocument {
  return {
    flowCode: 'inspector-test',
    flowName: 'Inspector test',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [],
    edges: [],
    limits: {}
  };
}
