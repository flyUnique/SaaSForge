import { Input } from 'antd';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ExternalSiteAccountFormModal } from './ExternalSiteAccountFormModal';

vi.mock('../../credentials/CredentialSelect',()=>({CredentialSelect:({value,onChange}:{value?:string;onChange?:(v:string)=>void})=><Input aria-label="通用凭据" value={value} onChange={e=>onChange?.(e.target.value)}/>}));
describe('ExternalSiteAccountFormModal' , () => {
  afterEach(cleanup);

  it('submits the configured site and explicit owner with credentials', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    render(<ExternalSiteAccountFormModal open account={null} onCancel={() => undefined} onSubmit={onSubmit} />);

    await user.type(screen.getByLabelText('归属主体类型'), 'SYS_USER');
    await user.type(screen.getByLabelText('归属主体 ID'), '1001');
    await user.type(screen.getByLabelText('站点'), 'configured-site');
    await user.type(screen.getByLabelText('账号别名'), 'Sample account');
    await user.type(screen.getByLabelText('登录 ID'), 'sample-user');
    await user.type(screen.getByLabelText('通用凭据'), '41');
    await user.click(screen.getByRole('button', { name: '保存账号' }));

    await waitFor(() => expect(onSubmit).toHaveBeenCalledTimes(1));
    expect(onSubmit.mock.calls[0][0]).toEqual({
      ownerType: 'SYS_USER', ownerId: '1001', siteCode: 'configured-site', accountAlias: 'Sample account', loginId: 'sample-user',
      authMode: 'PASSWORD', credentialId:'41',oauthConnectionId:undefined, siteProfile: {}
    });
  });
});
