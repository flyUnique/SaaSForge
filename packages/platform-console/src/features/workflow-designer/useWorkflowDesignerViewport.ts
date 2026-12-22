import { useEffect } from 'react';

/** The canvas and inspector manage their own responsive widths; other console routes keep their defaults. */
export function useWorkflowDesignerViewport() {
  useEffect(() => {
    const root = window.document.documentElement;
    const alreadyActive = root.classList.contains('workflow-designer-route');
    root.classList.add('workflow-designer-route');
    return () => { if (!alreadyActive) root.classList.remove('workflow-designer-route'); };
  }, []);
}
