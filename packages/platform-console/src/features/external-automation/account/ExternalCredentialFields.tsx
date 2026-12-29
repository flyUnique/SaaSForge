import { Form } from 'antd';
import { useState } from 'react';

import { externalCredentialKinds } from '../../../entities/external-automation/credentialKinds';
import type { ExternalAuthMode, ExternalCredentialSelection } from '../../../entities/external-automation/types';
import { CredentialConnectionSelect } from '../../credentials/CredentialConnectionSelect';
import { CredentialSelect } from '../../credentials/CredentialSelect';

export function ExternalCredentialFields({ mode }: { mode?: ExternalAuthMode }) {
  const form = Form.useFormInstance<ExternalCredentialSelection>();
  const credentialId = Form.useWatch('credentialId', form);
  const [clientId, setClientId] = useState<string>();

  return <>
    <Form.Item name="credentialId" label="通用凭据" rules={[{ required: true }]}>
      <CredentialSelect
        kinds={externalCredentialKinds(mode)}
        onItemChange={item => {
          form.setFieldValue('oauthConnectionId', undefined);
          setClientId(item?.kind === 'OAUTH2_CLIENT' ? item.id : undefined);
        }}
      />
    </Form.Item>
    {mode === 'OAUTH' && clientId && credentialId === clientId && (
      <Form.Item name="oauthConnectionId" label="OAuth 连接（授权码模式需选择）" preserve={false}>
        <CredentialConnectionSelect credentialId={clientId} />
      </Form.Item>
    )}
  </>;
}
