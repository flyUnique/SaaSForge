import { Segmented } from 'antd';
import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';

import type { PlatformConsoleMenuItem } from '../../types';
import { AGENT_WORKSPACE_LABEL, getAgentWorkspaceSections } from './agentWorkspaceNavigation';
import './agent-workspace.css';

type Props = {
  visibleMenus: PlatformConsoleMenuItem[];
  activeMenu?: PlatformConsoleMenuItem;
  children: ReactNode;
};

export function AgentWorkspace({ visibleMenus, activeMenu, children }: Props) {
  const navigate = useNavigate();
  const sections = getAgentWorkspaceSections(visibleMenus);
  const activeSection = sections.find(section => section.entries.some(entry => entry.key === activeMenu?.key));

  return (
    <section className="agent-workspace" aria-label={AGENT_WORKSPACE_LABEL}>
      {activeSection && activeSection.entries.length > 1 && (
        <nav className="agent-workspace-subnav" aria-label={`${activeSection.label}导航`}>
          <Segmented
            aria-label={`${activeSection.label}页面`}
            value={activeMenu?.path}
            options={activeSection.entries.map(entry => ({ label: entry.label, value: entry.path }))}
            onChange={path => navigate(path)}
          />
        </nav>
      )}
      <div className="agent-workspace-content">{children}</div>
    </section>
  );
}
