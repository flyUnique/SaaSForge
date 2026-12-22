import { useEffect } from 'react';

import {
  FlowNodeFormData,
  HistoryService,
  type FormModelV2,
  usePlayground,
  useService,
  WorkflowDocument,
  WorkflowLineEntity,
  WorkflowSelectService,
  type WorkflowJSON,
} from '@flowgram-adapter/free-layout-editor';

import { call, inspectProperties, publishCanvas, readonly, register, setCanvasRevision, waitForCanvasLayout } from './saasforge-bridge';
import { LayoutPanelKey } from '@/constants';
import { EDGE_PROPERTIES_PANEL } from './saasforge-properties';
import { useFloatLayoutService } from '@/hooks';

function edgeKey(edge: WorkflowJSON['edges'][number]) {
  return JSON.stringify([edge.sourceNodeID, edge.sourcePortID, edge.targetNodeID, edge.targetPortID]);
}

function lineIdentity(line: WorkflowLineEntity) {
  return JSON.stringify(['edge', line.info.from, line.info.fromPort, line.info.to]);
}

function sameNodes(current: WorkflowJSON, next: WorkflowJSON) {
  if (current.nodes.length !== next.nodes.length) return false;
  const nodes = new Map(current.nodes.map(node => [node.id, node]));
  return next.nodes.every(node => {
    const before = nodes.get(node.id);
    return before?.type === node.type
      && Math.abs((before.meta?.position?.x ?? 0) - (node.meta?.position?.x ?? 0)) < 0.001
      && Math.abs((before.meta?.position?.y ?? 0) - (node.meta?.position?.y ?? 0)) < 0.001;
  });
}

export function useSaaSForgeWorkspace() {
  const document = useService<WorkflowDocument>(WorkflowDocument);
  const selection = useService(WorkflowSelectService);
  const history = useService(HistoryService);
  const playground = usePlayground();
  const panels = useFloatLayoutService();

  useEffect(() => {
    let applying = false;
    let publishFrame = 0;
    let syncTask = Promise.resolve();
    let selectionRevision = 0;
    const flush = async () => {
      await waitForCanvasLayout();
      await syncTask;
      if (publishFrame) cancelAnimationFrame(publishFrame);
      publishFrame = 0;
      if (!readonly && !applying) await publishCanvas(document.toJSON());
    };
    const change = document.onContentChange(() => {
      if (readonly || applying) return;
      if (publishFrame) cancelAnimationFrame(publishFrame);
      publishFrame = requestAnimationFrame(() => { void flush().catch(() => {}); });
    });
    const selected = selection.onSelectionChanged(() => {
      if (applying) return;
      const revision = ++selectionRevision;
      const node = selection.activatedNode;
      const line = selection.selection.length === 1 ? selection.selection[0] : undefined;
      const value = node ? { type: 'node', nodeKey: node.id }
        : line instanceof WorkflowLineEntity ? {
          type: 'edge',
          sourceNodeKey: line.info.from,
          sourcePort: line.info.fromPort,
          targetNodeKey: line.info.to,
        } : { type: 'none' };
      if (inspectProperties && !node && line instanceof WorkflowLineEntity) {
        panels.open(EDGE_PROPERTIES_PANEL, 'right', { identity: lineIdentity(line) });
      } else if (panels.right.key === EDGE_PROPERTIES_PANEL) {
        panels.close('right');
      } else if (node && panels.right.key === LayoutPanelKey.NodeForm) {
        panels.open(LayoutPanelKey.NodeForm, 'right', { node });
      }
      void call('selection', value).then(async accepted => {
        if (accepted || revision !== selectionRevision) return;
        // A newly inserted element may not have reached the authoring document yet.
        await flush();
        if (revision === selectionRevision) await call('selection', value);
      }).catch(() => {});
    });

    const applySync = async ({ canvas: next, revision }: { canvas: WorkflowJSON; revision: number }) => {
      applying = true;
      history.stop();
      try {
        const current = document.toJSON();
        const currentEdges = new Set(current.edges.map(edgeKey));
        if (!sameNodes(current, next) || next.edges.some(edge => !currentEdges.has(edgeKey(edge)))) {
          await document.reload(next);
          history.clear();
          setCanvasRevision(revision);
          return;
        }
        const nextEdges = new Set(next.edges.map(edgeKey));
        for (const line of document.linesManager.getAllLines()) {
          if (line.info.to && !nextEdges.has(edgeKey({
            sourceNodeID: line.info.from,
            sourcePortID: line.info.fromPort,
            targetNodeID: line.info.to,
            targetPortID: line.info.toPort,
          }))) {
            if (selection.selection.includes(line) && panels.right.key === EDGE_PROPERTIES_PANEL) {
              panels.close('right');
            }
            line.dispose();
          }
        }
        const nodes = new Map(document.getAllNodes().map(node => [node.id, node]));
        const currentNodes = new Map(current.nodes.map(node => [node.id, node.data]));
        for (const item of next.nodes) {
          const node = nodes.get(item.id);
          const form = node?.getData(FlowNodeFormData).getFormModel<FormModelV2>();
          const previous = currentNodes.get(item.id);
          if (JSON.stringify(previous?.nodeMeta) !== JSON.stringify(item.data?.nodeMeta)) {
            form?.setValueIn('nodeMeta', item.data?.nodeMeta);
          }
          for (const path of ['saasforgeSummary', 'saasforgePorts', 'saasforgeOrigin', 'saasforgeStatus']) {
            if (JSON.stringify(previous?.[path]) !== JSON.stringify(item.data?.[path])) {
              form?.setValueIn(path, item.data?.[path]);
            }
          }
        }
        setCanvasRevision(revision);
      } finally {
        if (!readonly) history.start();
        applying = false;
      }
    };
    const stopSync = register('sync', (payload: Parameters<typeof applySync>[0]) => {
      const next = syncTask.then(() => applySync(payload));
      syncTask = next.catch(() => {});
      return next;
    });
    const stopFlush = register('flush', async (id: string) => {
      try {
        await flush();
        await call('flushed', { id });
      } catch (error) {
        await call('flushed', { id, error: error instanceof Error ? error.message : '无法读取画布。' });
      }
    });
    const stopAddEdge = register('add-edge', async ({ id, edge }: {
      id: string;
      edge: { sourceNodeID: string; sourcePortID: string; targetNodeID: string; targetPortID: string };
    }) => {
      try {
        if (readonly || !inspectProperties) throw new Error('当前画布不可编辑。');
        await syncTask;
        await call('adding-edge', { id });
        history.startTransaction();
        try {
          const line = document.linesManager.createLine({
            from: edge.sourceNodeID, fromPort: edge.sourcePortID,
            to: edge.targetNodeID, toPort: edge.targetPortID,
          });
          if (!line) throw new Error('无法在画布上添加连线。');
        } finally {
          history.endTransaction();
        }
        await flush();
        await call('flushed', { id });
      } catch (error) {
        await call('flushed', { id, error: error instanceof Error ? error.message : '无法添加连线。' });
      }
    });
    const stopFocus = register('focus', async (value: { nodeKey?: string; field?: boolean; sourceNodeKey?: string; sourcePort?: string; targetNodeKey?: string }) => {
      await syncTask;
      if (value.nodeKey) {
        const node = document.getAllNodes().find(item => item.id === value.nodeKey);
        if (node) {
          const alreadySelected = selection.activatedNode === node;
          selection.selectNode(node);
          if (inspectProperties) panels.open(LayoutPanelKey.NodeForm, 'right', { node });
          if (!value.field || !alreadySelected) {
            await playground.config.scrollToView({
              entities: [node], scrollToCenter: true, easing: !window.matchMedia('(prefers-reduced-motion: reduce)').matches,
            });
          }
        }
        return;
      }
      const line = document.linesManager.getAllLines().find(item =>
        item.info.from === value.sourceNodeKey && item.info.fromPort === value.sourcePort && item.info.to === value.targetNodeKey);
      if (line) {
        selection.select(line);
        if (inspectProperties) panels.open(EDGE_PROPERTIES_PANEL, 'right', { identity: lineIdentity(line) });
      }
    });
    const stopRemoveEdge = register('remove-edge', async (identity: string) => {
      if (readonly || !inspectProperties) return;
      await syncTask;
      const line = document.linesManager.getAllLines().find(item => lineIdentity(item) === identity);
      if (!line || !document.linesManager.canRemove(line)) return;
      line.dispose();
      selection.selection = selection.selection.filter(item => !item.disposed);
    });

    return () => {
      if (publishFrame) cancelAnimationFrame(publishFrame);
      change.dispose();
      selected.dispose();
      stopSync();
      stopFlush();
      stopAddEdge();
      stopFocus();
      stopRemoveEdge();
    };
  }, [document, history, panels, playground, selection]);
}
