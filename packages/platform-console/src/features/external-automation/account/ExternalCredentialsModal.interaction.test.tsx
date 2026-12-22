import { Input } from 'antd';
import { act, fireEvent, screen, waitFor, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { afterEach, it, expect, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ExternalCredentialsModal } from './ExternalCredentialsModal';
vi.mock('../../credentials/CredentialSelect',()=>({CredentialSelect:({value,onChange}:{value?:string;onChange?:(v:string)=>void})=><Input aria-label="通用凭据" value={value} onChange={e=>onChange?.(e.target.value)}/>}));
afterEach(cleanup);
it('locks the captured credentials until submission settles without accepting lost input', async () => {
  let finish!: () => void;
  const submit = vi.fn((_value: Record<string, unknown>) => new Promise<void>(resolve => { expect(_value).toEqual({credentialId:'41'}); finish = resolve; }));
  function Subject() { const [open, setOpen] = useState(true); return <ExternalCredentialsModal open={open} account={null} onCancel={() => setOpen(false)} onSubmit={async value => { await submit(value); setOpen(false); }} />; }
  renderWithDesign(<Subject />);
  fireEvent.change(screen.getByLabelText('通用凭据'),{target:{value:'41'}});
  await userEvent.click(screen.getByRole('button', { name: '保存绑定' }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(screen.getByLabelText('通用凭据')).toBeDisabled();
  await userEvent.type(screen.getByLabelText('通用凭据'), 'after');
  expect(screen.getByLabelText('通用凭据')).toHaveValue('41');
  await act(async () => finish());
  expect(submit).toHaveBeenCalledWith({credentialId:'41'});
  expect(screen.queryByRole('dialog', { name: '更换凭据绑定' })).not.toBeInTheDocument();
});
