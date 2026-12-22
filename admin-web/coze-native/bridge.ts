import { useSyncExternalStore } from 'react';
import type { WorkflowJSON } from '@flowgram-adapter/free-layout-editor';

const channel = 'saasforge-coze-workflow';
const origin = window.location.origin;
const parameters = new URLSearchParams(window.location.hash.slice(1));
const token = parameters.get('token');
export const workflowId = parameters.get('workflowId') ?? '';
export const readonly = parameters.get('readonly') === '1';
export const inspectProperties = parameters.get('properties') === '1';
export const embedded = window.parent !== window && Boolean(token && workflowId);

export type Port = { portKey: string; label: string; direction: 'input' | 'output' };
export type NodeSummary = { label: string; value: string };
export type NodeTemplate = {
  type: string;
  title: string;
  description: string;
  color: string;
  category: string;
  enabled: boolean;
  saasforgePorts: Port[];
  saasforgeSummary: NodeSummary[];
};

const pending = new Map<string, {
  resolve: (value: unknown) => void;
  reject: (error: Error) => void;
  timer?: number;
}>();
const handlers = new Map<string, (value: any) => void | Promise<void>>();
let templates: NodeTemplate[] = [];
let palette: NodeTemplate[] = [];
let continuationPalette = false;
const catalogListeners = new Set<() => void>();
let layout: Promise<void> | undefined;
let canvasRevision = 0;

export function getTemplates() {
  return templates;
}

function subscribeCatalog(listener: () => void) {
  catalogListeners.add(listener);
  return () => catalogListeners.delete(listener);
}

export function useCatalog() {
  return useSyncExternalStore(subscribeCatalog, () => palette);
}

function refreshPalette() {
  palette = continuationPalette
    ? templates.filter(item => item.saasforgePorts.some(port => port.direction === 'output'))
    : templates;
  catalogListeners.forEach(listener => listener());
}

export function setContinuationPalette(enabled: boolean) {
  continuationPalette = enabled;
  refreshPalette();
}

register('catalog', (value: NodeTemplate[]) => {
  templates = value;
  refreshPalette();
});

export async function initialize() {
  const result = await call('initialize') as { templates: NodeTemplate[] };
  templates = result.templates;
  refreshPalette();
}

export function call(method: string, value?: unknown): Promise<unknown> {
  const requestId = Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join('');
  return new Promise((resolve, reject) => {
    // A canvas change may be waiting for the author's confirmation.
    const timer = ['canvas', 'continuation'].includes(method) ? undefined : window.setTimeout(() => {
      pending.delete(requestId);
      reject(new Error('工作流编辑器与控制台的连接超时。'));
    }, 8000);
    pending.set(requestId, { resolve, reject, timer });
    window.parent.postMessage({ channel, token, requestId, method, value }, origin);
  });
}

export function register(method: string, handler: (value: any) => void | Promise<void>) {
  handlers.set(method, handler);
  return () => {
    if (handlers.get(method) === handler) handlers.delete(method);
  };
}

window.addEventListener('message', event => {
  if (event.source !== window.parent || event.origin !== origin) return;
  const message = event.data;
  if (message?.channel !== channel || message.token !== token) return;
  const request = pending.get(message.requestId);
  if (request) {
    window.clearTimeout(request.timer);
    pending.delete(message.requestId);
    if (message.ok) request.resolve(message.value);
    else request.reject(new Error(message.error ?? '工作流操作失败。'));
    return;
  }
  const handler = handlers.get(message.method);
  if (handler) {
    void Promise.resolve(handler(message.value)).catch(error => {
      void call('error', error instanceof Error ? error.message : '工作流操作失败。').catch(() => {});
    });
  }
});

export function setCanvasRevision(revision: number) {
  canvasRevision = revision;
}

export function publishCanvas(document: WorkflowJSON) {
  return call('canvas', { revision: canvasRevision, canvas: document });
}

export async function openTrial(readCanvas: () => WorkflowJSON, nodeKey?: string) {
  await waitForCanvasLayout();
  await publishCanvas(readCanvas());
  await call('trial', nodeKey ? { nodeKey } : undefined);
}

export function runCanvasLayout(task: () => Promise<void>) {
  const pendingLayout = task();
  layout = pendingLayout;
  return pendingLayout.finally(() => {
    if (layout === pendingLayout) layout = undefined;
  });
}

export async function waitForCanvasLayout() {
  await layout;
}

const iconByType: Record<string, string> = {
  '1': 'start', '2': 'end', '20001': 'input', '20002': 'condition', '20003': 'batch',
  '20004': 'variable-merge', '20005': 'loop', '20006': 'question', '20007': 'output',
  '20008': 'http', '20009': 'plugin', '20010': 'llm', '20011': 'code', '20012': 'workflow'
};

function templateList() {
  const catalog = templates;
  const groups = new Map<string, string[]>();
  for (const item of catalog) {
    const group = groups.get(item.category) ?? [];
    group.push(item.type);
    groups.set(item.category, group);
  }
  return {
    code: 0,
    data: {
      template_list: catalog.map(item => ({
        id: item.type,
        type: Number(item.type),
        node_type: item.type,
        name: item.title,
        desc: item.description,
        color: item.color,
        icon_url: '/coze-workflow/workflow-icons/icon-' + iconByType[item.type] + '.jpg',
        support_batch: 1
      })),
      cate_list: [...groups].map(([name, node_type_list]) => ({ name, node_type_list }))
    }
  };
}

export async function workflowCall(method: string) {
  if (method === 'NodeTemplateList') return templateList();
  if (method === 'GetCanvasInfo') return call('load');
  if (method === 'QueryWorkflowNodeTypes') return { code: 0, data: { node_types: [] } };
  if (method === 'NodePanelSearch') return { code: 0, data: {} };
  return { code: 0, data: {} };
}
