import { ConfigProvider, Segmented } from 'antd';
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
          {/* The route can change again before a sliding indicator finishes. */}
          <ConfigProvider theme={{ token: { motion: false } }}>
            <Segmented
              tabIndex={-1}
              onKeyDownCapture={event => {
                // Native radios already move focus and fire change. A second change pushes the same route twice.
                if (event.key.startsWith('Arrow')) event.stopPropagation();
              }}
              aria-label={`${activeSection.label}页面`}
              value={activeMenu?.path}
              options={activeSection.entries.map(entry => ({ label: entry.label, value: entry.path }))}
              onChange={path => navigate(path)}
            />
          </ConfigProvider>
        </nav>
      )}
      <div className="agent-workspace-content">{children}</div>
    </section>
  );
}
