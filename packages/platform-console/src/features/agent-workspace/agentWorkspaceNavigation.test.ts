import { describe, expect, it } from 'vitest';

import { platformMenuItems } from '../../menu';
import { filterPlatformMenuItemsByPermissions } from '../../permissions';
import { AGENT_WORKSPACE_LABEL, getAgentWorkspaceEntryPath, getAgentWorkspaceSections } from './agentWorkspaceNavigation';

describe('Agent workspace navigation', () => {
  it('does not offer removed built-in services even when their previous permissions are granted', () => {
    const visible = filterPlatformMenuItemsByPermissions(platformMenuItems,
      new Set(['knowledge:document:read', 'knowledge:memory:read', 'agent:evaluation:read', 'agent:evaluation:review', 'agent:approval:read']),
      new Set(), 'ORGANIZATION', 'RUNTIME_CENTER');
    expect(getAgentWorkspaceSections(visible)).toEqual([]);
    expect(getAgentWorkspaceEntryPath(visible)).toBeUndefined();
  });

  it('places every Agent menu in exactly one tab without dropping its original path', () => {
    const entries = getAgentWorkspaceSections(platformMenuItems).flatMap(section => section.entries);
    const canonical = platformMenuItems.filter(menu => menu.group === AGENT_WORKSPACE_LABEL);
    expect(canonical.map(menu => menu.key).sort()).toEqual([
      'im-console', 'im-operations',
      'agent-console', 'im-channels', 'im-bindings', 'ai-invocations', 'ai-models', 'ai-use-cases'
    ].sort());
    expect(getAgentWorkspaceSections(platformMenuItems).find(section => section.key === 'ai')?.entries.map(entry => entry.key))
      .toEqual(['ai-invocations', 'ai-models', 'ai-use-cases']);
    expect(entries.map(entry => entry.path).sort()).toEqual(canonical.map(menu => menu.path).sort());
    expect(new Set(entries.map(entry => entry.key)).size).toBe(entries.length);
  });

  it('opens model governance under models and prompts with only model-read authorization', () => {
    const visible = filterPlatformMenuItemsByPermissions(platformMenuItems, new Set(['ai:model:read']), new Set(), 'ADMIN', 'PLATFORM_CONFIG');
    expect(getAgentWorkspaceSections(visible)).toEqual([{ key: 'ai', label: '模型与提示词',
      entries: [{ key: 'ai-models', label: '模型管理', path: '/platform/ai/models' }] }]);
    const active = visible.find(menu => menu.key === 'ai-models');
    expect(getAgentWorkspaceEntryPath(visible, active)).toBe('/platform/ai/models');
  });


});
