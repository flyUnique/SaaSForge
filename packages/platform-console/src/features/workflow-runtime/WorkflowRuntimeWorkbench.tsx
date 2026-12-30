import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { ArrowLeftOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Descriptions, Empty, List, Select, Space, Spin, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useRef, useState, type ComponentRef } from 'react';
import { Link, useNavigate } from 'react-router-dom';

import type { WorkflowNodeRun } from '../../entities/workflow/types';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { CozeWorkflowDesigner } from '../workflow-designer/CozeWorkflowDesigner';
import { fromTemplateDetail } from '../workflow-designer/workflowGraphMapper';
import { buildWorkflowRuntimeOverlay } from '../workflow-designer/workflowRuntimeOverlay';
import type { WorkflowDesignerSelection } from '../workflow-designer/workflowDesignerModel';
import { RuntimeFactsPanel } from './RuntimeFactsPanel';
import { WorkflowApprovalActions } from './WorkflowApprovalActions';
import { WorkflowFormWorkbench, type WorkflowFormNavigationProtection } from './WorkflowFormWorkbench';
import { useWorkflowRuntime } from './useWorkflowRuntime';
import { selectWorkflowNodeRun } from './workflowRuntimeSelection';
import {
  formatDateTime, isOpenWorkflowNode, nodeRunOptionLabel, nodeRunStatusTone, nodeStatusLabel, waitReasonLabel,
  workflowOwnerLabel, workflowWorkCategories, workflowWorkCategory
} from './workflowRuntimePresentation';

export function WorkflowRuntimeWorkbench({ runId, returnPath }: { runId?: string; returnPath: string }) {
  const navigate = useNavigate();
  const [tab, setTab] = useState('work');
  const workbench = useRef<HTMLDivElement>(null);
  const focusNode = useRef(false);
  const { runtime, template, loading, error, loadRuntime, nodeDetail, detailLoading, detailError, loadNodeDetail,
    loadEvents, eventStatus, hasMoreEvents } = useWorkflowRuntime(runId, tab === 'records');
  const eventsLoading = eventStatus === 'loading';
  const nodeActions = useActionGroupFocus(detailLoading);
  const eventActions = useActionGroupFocus(eventsLoading);
  const retryDetail = useRef<HTMLButtonElement>(null);
  const eventAction = eventsLoading ? '正在加载事件' : eventStatus === 'error'
    ? '重试加载事件' : hasMoreEvents ? '加载更多事件' : '检查新事件';
  const [selection, setSelection] = useState<WorkflowDesignerSelection>({ type: 'none' });
  const [explicitNodeRunId, setExplicitNodeRunId] = useState<string>();
  const [formProtection, setFormProtection] = useState(() => new Map<string, WorkflowFormNavigationProtection>());
  const recordFormProtection = useCallback((nodeRunId: string, protection?: WorkflowFormNavigationProtection) => {
    setFormProtection(current => {
      if (current.get(nodeRunId) === protection) return current;
      const next = new Map(current);
      if (protection) next.set(nodeRunId, protection);
      else next.delete(nodeRunId);
      return next;
    });
  }, []);
  // Multiple active forms share the data router's single blocker.
  const dirty = formProtection.size > 0;
  const pending = [...formProtection.values()].includes('pending');
  const navigation = useDraftNavigationGuard(dirty, () => navigate(returnPath, { state: { restoreListLink: true } }), { pending });
  const selectedKey = selection.type === 'node' ? selection.nodeKey : undefined;
  const selectedRun = selectWorkflowNodeRun(runtime?.nodeRuns ?? [], selectedKey, explicitNodeRunId);
  const selectedNodeRunId = selectedRun?.nodeRunId;
  const selectedNodeVersion = selectedRun?.versionNo;
  useEffect(() => {
    void loadNodeDetail(selectedNodeRunId);
  }, [loadNodeDetail, selectedNodeRunId, selectedNodeVersion]);
  const document = useMemo(() => template ? fromTemplateDetail(template) : undefined, [template]);
  const overlay = useMemo(() => runtime ? buildWorkflowRuntimeOverlay(runtime) : undefined, [runtime]);
  const openNodes = runtime?.run.status === 'ACTIVE' ? runtime.nodeRuns.filter(isOpenWorkflowNode) : [];
  const currentNodes = openNodes.some(node => node.status !== 'BLOCKED')
    ? openNodes.filter(node => node.status !== 'BLOCKED') : openNodes;
  const activeTask = (node: WorkflowNodeRun) => runtime?.approvalTasks.find(task => task.nodeRunId === node.nodeRunId && task.status === 'ACTIVE');
  const nodeName = (node: WorkflowNodeRun) => template?.nodes.find(item => item.nodeKey === node.nodeKey)?.nodeName ?? node.nodeKey;
  const owner = (node: WorkflowNodeRun) => workflowOwnerLabel(template?.nodes.find(item => item.nodeKey === node.nodeKey)?.ownerType);
  const deadline = currentNodes.map(node => activeTask(node)?.deadlineAt ?? node.deadlineAt)
    .filter((value): value is string => Boolean(value)).sort((a, b) => Date.parse(a) - Date.parse(b))[0];
  const hasSelectedDetail = Boolean(selectedRun && nodeDetail?.nodeRun.nodeRunId === selectedRun.nodeRunId);
  const detailRuntime = runtime && nodeDetail && hasSelectedDetail
    ? { ...runtime, attempts: nodeDetail.attempts, tokens: nodeDetail.tokens, approvalTasks: nodeDetail.approvalTasks,
      approvalDecisions: nodeDetail.approvalDecisions, joinSnapshots: nodeDetail.joinSnapshots ?? runtime.joinSnapshots,
      branchSnapshots: nodeDetail.branchSnapshots ?? runtime.branchSnapshots } : runtime;
  const complete = async (trigger: HTMLElement) => {
    const root = workbench.current;
    if (!root?.contains(trigger)) return;
    const active = root.ownerDocument.activeElement;
    if (active === trigger || active === root.ownerDocument.body) {
      root.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')?.focus();
    }
    await loadRuntime('after-action');
  };
  const openRecords = () => {
    focusNode.current = true;
    setTab('records');
  };
  // The first visit mounts the tab panel lazily. Later visits reuse its picker.
  const nodePicker = useCallback((picker: ComponentRef<typeof Select> | null) => {
    if (!picker || tab !== 'records' || !focusNode.current) return;
    focusNode.current = false;
    // rc-tabs reveals an already mounted panel after the ref is attached.
    const root = workbench.current;
    const owner = root?.ownerDocument;
    const active = owner?.activeElement;
    requestAnimationFrame(() => {
      if (owner && root?.isConnected && (owner.activeElement === active || owner.activeElement === owner.body)) picker.focus();
    });
  }, [tab]);

  function retryNode(trigger: HTMLElement, nodeRunId: string) {
    nodeActions.remember(trigger);
    nodeActions.focusResult(() => retryDetail.current
      ?? nodeActions.group.ref.current?.querySelector<HTMLElement>('[data-workflow-node-details]'));
    void loadNodeDetail(nodeRunId);
  }

  function readEvents(trigger: HTMLElement) {
    const firstNew = runtime?.events.length ?? 0;
    eventActions.remember(trigger);
    eventActions.focusResult(() => nodeActions.group.ref.current
      ?.querySelectorAll<HTMLElement>('[data-workflow-event]')[firstNew] ?? trigger);
    void loadEvents();
  }

  const viewNode = (node: WorkflowNodeRun) => {
    setExplicitNodeRunId(node.nodeRunId);
    setSelection({ type: 'node', nodeKey: node.nodeKey });
    openRecords();
  };

  return <Space ref={workbench} direction="vertical" size={16} style={{ width: '100%' }}>
    {navigation.hasRouter ? <DraftRouteGuard blocked={dirty} pending={pending} /> : null}
    <Card>
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Space style={{ width: '100%', justifyContent: 'space-between' }} wrap>
          <Space wrap>
            <Link to={returnPath} state={{ restoreListLink: true }} className="console-return-link" onClick={event => {
              if (navigation.hasRouter || !dirty || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
              event.preventDefault();
              void navigation.onBack();
            }}><ArrowLeftOutlined aria-hidden />返回运行查询</Link>
            <Typography.Title level={1} className="console-workspace-heading" style={{ margin: 0 }}>{template?.flowName ?? '流程办理'}</Typography.Title>
            {runtime ? <StatusTag tone={runtime.run.status === 'ACTIVE' ? 'processing' : runtime.run.status === 'COMPLETED' ? 'success' : 'default'}>
              {runtime.run.status === 'ACTIVE' ? '进行中' : runtime.run.status === 'COMPLETED' ? '已完成' : '已取消'}
            </StatusTag> : null}
          </Space>
          <Button icon={<ReloadOutlined aria-hidden />} onClick={() => void loadRuntime()} loading={loading}>刷新</Button>
        </Space>
        {runtime ? <Descriptions size="small" column={{ xs: 1, sm: 2 }}>
          <Descriptions.Item label="当前环节">{currentNodes.length ? [...new Set(currentNodes.map(nodeName))].join('、') : runtime.run.status === 'ACTIVE' ? '当前环节信息暂不可用' : '流程已结束'}</Descriptions.Item>
          <Descriptions.Item label="责任方">{currentNodes.length ? [...new Set(currentNodes.map(owner))].join('、') : runtime.run.status === 'ACTIVE' ? '未提供' : '无需处理'}</Descriptions.Item>
          <Descriptions.Item label="等待原因">{runtime.run.status === 'ACTIVE' ? waitReasonLabel(runtime.summary.waitReason) : '无需等待'}</Descriptions.Item>
          <Descriptions.Item label="截止时间">{formatDateTime(deadline)}{currentNodes.length > 1 && deadline ? '（最近截止）' : ''}</Descriptions.Item>
        </Descriptions> : null}
        {error ? <Alert type="error" showIcon message="运行信息加载失败" description={runtime ? '刷新失败，已保留上次加载的运行信息和未提交输入。' : '请确认运行 ID、模板版本和当前账号权限。'} /> : null}
      </Space>
    </Card>
    <Spin spinning={loading && !runtime}>
      {runtime && template && runId ? <Card>
        <ConsoleTabs tabListLabel="工作流办理" activeKey={tab} onChange={setTab} destroyOnHidden={false} items={[
          { key: 'work', label: '办理内容', children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
            {runtime.nodeRunsTruncated ? <Alert type="info" message="当前显示最多 200 个节点，优先展示待处理节点。" /> : null}
            {runtime.summary.nextWakeupAt ? <Typography.Text type="secondary">下次自动处理：{formatDateTime(runtime.summary.nextWakeupAt)}</Typography.Text> : null}
            {openNodes.length === 0 ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={runtime.run.status === 'ACTIVE' ? '当前没有可展示的办理信息，请刷新或查看流程进度。' : runtime.run.status === 'COMPLETED' ? '流程已完成，可查看流程进度与执行记录。' : '流程已取消，可查看执行记录。'} /> : null}
            {workflowWorkCategories.map(category => {
              const nodes = openNodes.filter(node => workflowWorkCategory(node) === category.key);
              if (!nodes.length) return null;
              return <section key={category.key} aria-label={category.label} style={{ width: '100%' }}>
                <Typography.Title level={2} className="console-section-heading" style={{ marginTop: 0 }}>{category.label} <Typography.Text type="secondary">{nodes.length}</Typography.Text></Typography.Title>
                <Space direction="vertical" size={12} style={{ width: '100%' }}>
                  {nodes.map(node => {
                    const task = activeTask(node);
                    const definition = document?.nodes.find(item => item.nodeKey === node.nodeKey);
                    return <Card size="small" key={node.nodeRunId} title={nodeName(node)} extra={<StatusTag tone={nodeRunStatusTone(node.status)}>{nodeStatusLabel(node.status)}</StatusTag>}>
                      <Space direction="vertical" size={12} style={{ width: '100%' }}>
                        <Space wrap><Typography.Text type="secondary">责任方：{owner(node)}</Typography.Text><Typography.Text type="secondary">截止时间：{formatDateTime(task?.deadlineAt ?? node.deadlineAt)}</Typography.Text></Space>
                        {node.nodeType === 'APPROVAL' && node.status === 'WAITING_APPROVAL' ? <WorkflowApprovalActions key={task?.taskId ?? node.nodeRunId} runId={runId} nodeRun={node} task={task} designerNode={definition} onComplete={complete} /> : null}
                        {runtime.run.flowMode === 'GRAPH' && node.nodeType === 'FORM' && ['READY', 'WAITING_SIGNAL'].includes(node.status) ? <WorkflowFormWorkbench runId={runId} nodeRunId={node.nodeRunId} onComplete={complete} onNavigationProtectionChange={recordFormProtection} /> : null}
                        <Button onClick={() => viewNode(node)}>查看节点详情</Button>
                      </Space>
                    </Card>;
                  })}
                </Space>
              </section>;
            })}
          </Space> },
          { key: 'progress', label: '流程进度', children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
            {runtime.nodeRuns.length > 0 ?
            <List dataSource={runtime.nodeRuns} renderItem={node => <List.Item key={node.nodeRunId} actions={[<Button key="details" type="link" aria-label={`执行详情：${nodeName(node)}`} onClick={() => viewNode(node)}>执行详情</Button>]}>
              <Space wrap><Typography.Text strong>{nodeName(node)}</Typography.Text><StatusTag tone={nodeRunStatusTone(node.status)}>{nodeStatusLabel(node.status)}</StatusTag><Typography.Text type="secondary">{owner(node)}</Typography.Text></Space>
            </List.Item>} /> : null}
            <Typography.Title level={2} className="console-section-heading" style={{ margin: 0 }}>运行态图</Typography.Title>
            {document && overlay ? <div style={{ height: 'clamp(360px, 60vh, 680px)', minHeight: 360, width: '100%' }}><CozeWorkflowDesigner key={runId} document={document} editable={false} runtimeOverlay={overlay} onSelectionChange={next => {
              setExplicitNodeRunId(undefined); setSelection(next); if (next.type === 'node') openRecords();
            }} /></div> : null}
          </Space> },
          { key: 'records', label: '执行记录', children: <Space {...nodeActions.group} direction="vertical" size={16} style={{ width: '100%' }}>
            <Descriptions size="small" column={{ xs: 1, sm: 2, lg: 4 }} bordered>
              <Descriptions.Item label="运行 ID">{runtime.run.runId}</Descriptions.Item>
              <Descriptions.Item label="流程编码">{runtime.run.flowCode}</Descriptions.Item>
              <Descriptions.Item label="版本">v{runtime.run.flowVersion}</Descriptions.Item>
              <Descriptions.Item label="执行模式">{runtime.run.flowMode}</Descriptions.Item>
            </Descriptions>
            <Select ref={nodePicker} aria-label="选择节点" placeholder="选择节点查看执行详情" value={selectedKey} style={{ width: '100%' }} options={template.nodes.map(node => ({ value: node.nodeKey, label: node.nodeName }))} onChange={nodeKey => { setExplicitNodeRunId(undefined); setSelection({ type: 'node', nodeKey }); }} />
            {selectedKey ? <Select aria-label="选择节点运行记录" value={selectedNodeRunId} disabled={!selectedRun} placeholder="无可选记录" style={{ width: '100%' }} options={runtime.nodeRuns.filter(node => node.nodeKey === selectedKey).map(node => ({ value: node.nodeRunId, label: nodeRunOptionLabel(node) }))} onChange={setExplicitNodeRunId} /> : null}
            {selectedRun && detailLoading ? <Typography.Text role="status">正在读取节点记录 {selectedRun.nodeRunId}…</Typography.Text> : null}
            {selectedRun && detailError ? <Alert type="warning" message={hasSelectedDetail ? '节点详情加载失败，已保留上次结果。' : '节点详情加载失败，请重试。'} action={<Button ref={retryDetail} onClick={event => retryNode(event.currentTarget, selectedRun.nodeRunId)}>重试详情</Button>} /> : null}
            {hasSelectedDetail && (nodeDetail?.attemptsTruncated || nodeDetail?.tokensTruncated || nodeDetail?.approvalDecisionsTruncated) ? <Alert type="info" message="节点历史已截断，当前展示最近的部分记录。" /> : null}
            <RuntimeFactsPanel eventStatus={eventStatus} selectedNodeKey={selectedKey} nodeRuns={selectedRun ? [hasSelectedDetail && nodeDetail ? nodeDetail.nodeRun : selectedRun] : []} runtime={detailRuntime ?? runtime} />
            <div {...eventActions.group}>
              <Button loading={eventsLoading} aria-busy={eventsLoading} aria-label={eventAction} onClick={event => readEvents(event.currentTarget)}>
                {eventAction}
              </Button>
            </div>
          </Space> }
        ]} />
      </Card> : null}
    </Spin>
  </Space>;
}
