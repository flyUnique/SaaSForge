import { EyeOutlined, MoreOutlined, ReloadOutlined } from '@ant-design/icons';
import { Space } from 'antd';
import { ActionMenu, type ActionMenuItem } from '../../shared/design/ActionMenu';
import { Link } from 'react-router-dom';

import type { WorkflowRun } from '../../entities/workflow/types';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePermission } from '../permissions/usePermission';

type Props = {
  run: WorkflowRun;
  returnTo: string;
  busy: boolean;
  onOpenFacts: (trigger: HTMLButtonElement) => Promise<void>;
  onDispatch: (idempotencyKey: string) => Promise<void>;
};

export function WorkflowRunListActions({ run, returnTo, busy, onOpenFacts, onDispatch }: Props) {
  const confirmAction = useConfirmAction();
  const runtimePath = `/platform/workflow-runs/${encodeURIComponent(run.runId)}/runtime`;
  const canRead = usePermission(['workflow:run:runtime-read']);
  const canDispatch = usePermission(['workflow:run:dispatch']);
  const items: ActionMenuItem[] = [];
  if (canRead) items.push({ key: 'facts', label: '查看运行事实', icon: <EyeOutlined />, onClick: trigger => void onOpenFacts(trigger) });
  if (canDispatch && run.status === 'ACTIVE') {
    items.push({ key: 'dispatch', label: '重新调度', icon: <ReloadOutlined />, onClick: () => {
      const idempotencyKey = `manual-dispatch-${crypto.randomUUID()}`;
      void confirmAction({
        title: `确认重新调度运行 ${run.runId}？`,
        content: '系统将重新检查可执行节点，并尝试继续处理。此操作不会代替人工提交表单或审批。',
        okText: '确定调度',
        cancelText: '取消',
        onConfirm: () => onDispatch(idempotencyKey),
        getErrorMessage: () => '工作流重新调度失败'
      });
    } });
  }
  return (
    <Space size={12}>
      {canRead ? (
        <Link to={runtimePath} data-list-entry={runtimePath} state={{ returnTo }}>
          {run.status === 'ACTIVE' ? '查看 / 办理' : '查看'}
        </Link>
      ) : null}
      {items.length ? (
        <ActionMenu items={items} disabled={busy} type="text" size="small" icon={<MoreOutlined />}
          aria-label={`更多操作：运行 ${run.runId}`} loading={busy}>更多</ActionMenu>
      ) : null}
    </Space>
  );
}
