import { createCache, StyleProvider } from '@ant-design/cssinjs';
import { ConfigProvider } from 'antd';
import { type ReactNode, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

import { focusWorkflowDiagnosticField } from './workflowDiagnosticFocus';
import { workflowCozeTheme } from './workflowCozeTheme';
import { CozeWorkflowFormSections } from './CozeWorkflowFormSection';
import inspectorStyles from './WorkflowNodeInspector.css?inline';
import editorStyles from './WorkflowDataEditors.css?inline';
import propertiesStyles from './CozeWorkflowProperties.css?inline';
import jsonEditorStyles from '../../shared/ui/JsonEditor/JsonEntryList.css?inline';

export type WorkflowPropertyFocus = { field?: string; requestId: number };

export function CozeWorkflowProperties({ slot, focus, onFocusApplied, children }: {
  slot: HTMLElement;
  focus?: WorkflowPropertyFocus;
  onFocusApplied: (focus: WorkflowPropertyFocus) => void;
  children: ReactNode;
}) {
  const owner = slot.ownerDocument;
  const [cache] = useState(createCache);
  const root = useRef<HTMLDivElement>(null);

  useLayoutEffect(() => {
    if (!focus?.field || !root.current) return;
    const view = owner.defaultView!;
    let frame = 0;
    // The native card commits its content outlet before the SaaSForge fields can mount.
    const waitUntil = view.performance.now() + 500;
    const apply = () => {
      if (!root.current) return;
      if (!focusWorkflowDiagnosticField(root.current, focus.field)) {
        if (view.performance.now() < waitUntil) {
          frame = view.requestAnimationFrame(apply);
          return;
        }
        focusWorkflowDiagnosticField(root.current, 'config');
      }
      onFocusApplied(focus);
    };
    frame = view.requestAnimationFrame(apply);
    return () => view.cancelAnimationFrame(frame);
  }, [focus, onFocusApplied, owner]);

  return createPortal(
    <StyleProvider cache={cache} container={owner.head}>
      <ConfigProvider componentSize="small" theme={workflowCozeTheme} getPopupContainer={() => owner.body}>
        <style>{inspectorStyles + editorStyles + jsonEditorStyles + propertiesStyles}</style>
        <div ref={root} className="coze-workflow-properties" data-testid="workflow-properties">
          <CozeWorkflowFormSections.Provider value={slot.dataset.saasforgeNativeSections === 'true'}>
            {children}
          </CozeWorkflowFormSections.Provider>
        </div>
      </ConfigProvider>
    </StyleProvider>,
    slot
  );
}
