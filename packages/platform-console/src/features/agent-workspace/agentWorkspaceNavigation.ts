import type { PlatformConsoleMenuItem } from '../../types';

export const AGENT_WORKSPACE_KEY = 'agent-workspace';
export const AGENT_WORKSPACE_LABEL = 'Agent 工作台';

const sections = [
  { key: 'conversations', label: '会话', entries: [
    { key: 'im-console', label: '会话列表' },
    { key: 'im-operations', label: '会话运营' }
  ] },
  { key: 'agents', label: 'Agent 管理', entries: [
    { key: 'agent-console', label: 'Agent 管理' }
  ] },
  { key: 'connections', label: '接入配置', entries: [
    { key: 'im-channels', label: 'IM 渠道' },
    { key: 'im-bindings', label: '外部身份' }
  ] },
  { key: 'ai', label: '模型与提示词', entries: [
    { key: 'ai-invocations', label: 'AI 调用' },
    { key: 'ai-models', label: '模型管理' },
    { key: 'ai-use-cases', label: '用例与提示词' }
  ] }
] as const;

const workspaceMenuKeys = new Set<string>(sections.flatMap(section => section.entries.map(entry => entry.key)));

export function isAgentWorkspaceMenu(item: PlatformConsoleMenuItem | undefined): boolean {
  return item !== undefined && workspaceMenuKeys.has(item.key);
}

/** Project already-authorized canonical menu entries; never creates broader permissions or routes. */
export function getAgentWorkspaceSections(visibleMenus: PlatformConsoleMenuItem[]) {
  const byKey = new Map(visibleMenus.map(menu => [menu.key, menu]));
  return sections.map(section => ({
    key: section.key,
    label: section.label,
    entries: section.entries.flatMap(entry => {
      const menu = byKey.get(entry.key);
      return menu ? [{ key: entry.key, label: entry.label, path: menu.path }] : [];
    })
  })).filter(section => section.entries.length > 0);
}

export function getAgentWorkspaceEntryPath(visibleMenus: PlatformConsoleMenuItem[], activeMenu?: PlatformConsoleMenuItem) {
  if (isAgentWorkspaceMenu(activeMenu) && visibleMenus.some(menu => menu.path === activeMenu?.path)) {
    return activeMenu?.path;
  }
  return getAgentWorkspaceSections(visibleMenus)[0]?.entries[0]?.path;
}
