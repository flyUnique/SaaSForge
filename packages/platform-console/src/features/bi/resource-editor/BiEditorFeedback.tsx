import { Alert } from 'antd';
import { useLayoutEffect, useRef } from 'react';
import type { BiVersionStatus } from '../../../entities/bi/commonTypes';
import { versionStatusLabel } from './biLifecycleModel';

// The sticky action bar can be on screen while the response is several screens away.
export function focusBiFeedback(target: HTMLElement | null) {
  if (!target || target.closest('[hidden], [inert], [aria-hidden="true"]')) return;
  const doc = target.ownerDocument;
  const active = doc.activeElement;
  if (active !== doc.body && !target.closest('.analytics-editor-shell')?.contains(active)) return;
  target.focus({ preventScroll: true });
  target.scrollIntoView?.({ block: 'center' });
}

export function BiEditorError({ message }: { message: string | undefined }) {
  if (!message) return null;
  return (
    <Alert type="error" showIcon message={
      <span key={message} tabIndex={-1} ref={focusBiFeedback}>{message}</span>
    } />
  );
}

type EditorVersion = { versionId: string; revisionNo: number; status: BiVersionStatus };

export function BiDefinitionNotice({ version, canWrite }: { version?: EditorVersion; canWrite: boolean }) {
  const previous = useRef<EditorVersion>();
  const status = useRef<HTMLSpanElement>(null);
  useLayoutEffect(() => {
    const before = previous.current;
    previous.current = version;
    if (before?.status === 'DRAFT' && version?.status === 'PUBLISHED' && before.versionId === version.versionId) {
      focusBiFeedback(status.current);
    }
  }, [version]);

  if (!version || version.status === 'DRAFT') return null;
  return (
    <Alert type={version.status === 'PUBLISHED' ? 'success' : 'info'} showIcon
      message={<span role="status" tabIndex={-1} ref={status}>
        版本 {version.revisionNo} {versionStatusLabel(version.status)} · 版本定义只读
      </span>}
      description={canWrite
        ? '名称和描述可通过“保存信息”维护。修改定义请在资源列表创建草稿。'
        : '修改定义请在资源列表创建草稿。'}
    />
  );
}

export function BiPreviewHeading() {
  return <span role="heading" aria-level={3} tabIndex={-1} ref={focusBiFeedback}>预览结果</span>;
}
