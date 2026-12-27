import { Modal, Spin } from 'antd';
import type { ReactNode } from 'react';

export function TenantSwitchBoundary({ pending, children }: { pending: boolean; children: ReactNode }) {
  return <>
    <div style={{ display: 'contents' }} {...(pending ? { inert: '' } : {})}>{children}</div>
    {pending && <Modal open title="正在切换租户" footer={null} closable={false} keyboard={false}
      maskClosable={false} centered zIndex={1200}>
      <Spin /> 正在确认目标租户的访问权限…
    </Modal>}
  </>;
}
