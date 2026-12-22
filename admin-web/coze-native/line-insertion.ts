import {
  getAntiOverlapPosition,
  HistoryService,
  WorkflowSelectService,
  type WorkflowLineEntity,
  type WorkflowNodeJSON,
  type WorkflowNodePanelService,
} from '@flowgram-adapter/free-layout-editor';
import { Toast } from '@coze-arch/coze-design';
import { LayoutPanelKey } from '@/constants';
import { WorkflowFloatLayoutService } from '@/services/workflow-float-layout-service';

import { call, getTemplates, setContinuationPalette } from './saasforge-bridge';

export async function insertSaaSForgeNodeAtLine(
  line: WorkflowLineEntity,
  panel: WorkflowNodePanelService,
  position: { x: number; y: number },
) {
  setContinuationPalette(true);
  const choice = await panel.singleSelectNodePanel({
    position,
    containerNode: line.from.parent,
    panelProps: { enableScrollClose: true },
  }).finally(() => setContinuationPalette(false));
  if (!choice || line.disposed || !line.info.to) return;

  const template = getTemplates().find(item => item.type === String(choice.nodeType));
  const input = template?.saasforgePorts.find(port => port.direction === 'input');
  if (!template?.enabled || !input) return;

  try {
    const output = await call('continuation', template.type);
    if (typeof output !== 'string' || line.disposed || !line.info.to) return;
    const history = line.getService(HistoryService);
    const selection = line.getService(WorkflowSelectService);
    const { document, info } = line;
    const nodeId = Array.from(crypto.getRandomValues(new Uint8Array(12)), byte => byte.toString(16).padStart(2, '0')).join('');
    history.startTransaction();
    try {
      const nodePosition = getAntiOverlapPosition(document, { x: position.x, y: position.y });
      const node = document.createWorkflowNodeByType(
        choice.nodeType, nodePosition, { ...(choice.nodeJSON as WorkflowNodeJSON), id: nodeId }, line.from.parent?.id,
      );
      const incoming = document.linesManager.createLine({
        from: info.from, fromPort: info.fromPort, to: node.id, toPort: input.portKey,
      });
      const outgoing = document.linesManager.createLine({
        from: node.id, fromPort: output, to: info.to, toPort: info.toPort,
      });
      if (!incoming || !outgoing) throw new Error('无法连接插入节点。');
      line.dispose();
      selection.selectNode(node);
      node.getService(WorkflowFloatLayoutService).open(LayoutPanelKey.NodeForm, 'right', { node });
    } catch (error) {
      document.getNode(nodeId)?.dispose();
      throw error;
    } finally {
      history.endTransaction();
    }
  } catch (error) {
    Toast.warning({ content: error instanceof Error ? error.message : '无法插入节点。' });
  }
}
