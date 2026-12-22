import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { PlayCircleOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { useState } from 'react';

import type { WorkflowTemplateSummary } from '../../entities/workflow/types';
import { useAuth } from '../auth/AuthProvider';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { usePermission } from '../permissions/usePermission';
import { WorkflowStartDialog } from './WorkflowStartDialog';

type Props = {
  template?: WorkflowTemplateSummary;
  onAccepted?: () => void;
};

export function WorkflowStartButton(props: Props) {
  const { me, rolesSet, sessionVersion } = useAuth();
  const start = usePermission(['workflow:run:start']);
  const canRead = usePermission(['workflow:run:runtime-read']);
  if (!start || me?.principal.principalType !== 'SYS_USER' || me.authMethod !== 'BEARER'
      || !hasAllDataScopes(['workflow:run'], me.dataScopes, rolesSet)) return null;
  const storageKey = ['workflow.start', me.app.appId, me.tenant.tenantId, me.principal.principalId].join(':');
  return <Launcher key={storageKey + ':' + sessionVersion} {...props} storageKey={storageKey}
    appId={me.app.appId} tenantId={me.tenant.tenantId} canRead={canRead} />;
}

function Launcher(props: Omit<Parameters<typeof WorkflowStartDialog>[0], 'onClose'>) {
  const [open, setOpen] = useState(false);
  useOverlayFocusRestore(open);
  return <>
    <Button type={props.template ? 'link' : 'primary'} icon={<PlayCircleOutlined aria-hidden="true" />} onClick={() => setOpen(true)}>
      启动工作流
    </Button>
    {open && <WorkflowStartDialog {...props} onClose={() => setOpen(false)} />}
  </>;
}
