import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { App } from 'antd';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { CredentialEditor } from './CredentialEditor';
vi.mock('../../shared/hooks/useEditorInteraction', async () => await vi.importActual('../../shared/hooks/useEditorInteraction'));
afterEach(cleanup);
describe('credential material editing',()=>{
 it('protects a material draft on router back and clears it only after discard', async () => {
  const router = createMemoryRouter([{path:'/list',element:<div>凭据列表</div>},{path:'/new',element:<CredentialEditor open onClose={vi.fn()} onSaved={vi.fn()}/>}],
    { initialEntries:['/list','/new'] });
  const user=userEvent.setup();
  render(<App><RouterProvider router={router}/></App>);
  fireEvent.change(screen.getByLabelText('凭据编码'),{target:{value:'fixture-only'}});
  const event = new Event('beforeunload',{cancelable:true});
  window.dispatchEvent(event);
  expect(event.defaultPrevented).toBe(true);
  await router.navigate(-1);
  await user.click(await screen.findByRole('button',{name:'继续编辑'}));
  expect(screen.getByLabelText('凭据编码')).toHaveValue('fixture-only');
  await waitFor(() => expect(screen.queryByText('继续编辑')).not.toBeInTheDocument());
  await router.navigate(-1);
  await user.click(await screen.findByRole('button',{name:/^离\s*开$/}));
  expect(await screen.findByText('凭据列表')).toBeVisible();
  await router.navigate(1);
  expect(await screen.findByLabelText('凭据编码')).toHaveValue('');
 });
 it('preserves failed input, rejects duplicate submit, and clears secrets on close',async()=>{
  const storage=vi.spyOn(Storage.prototype,'setItem');
  const submit=vi.fn().mockRejectedValue(new Error('synthetic failure'));
  const close=vi.fn();
  const view=render(<App><CredentialEditor open onClose={close} onSaved={vi.fn()} onSubmit={submit}/></App>);
  fireEvent.change(screen.getByLabelText('凭据编码'),{target:{value:'example'}});
  fireEvent.change(screen.getByLabelText('名称'),{target:{value:'演示'}});
  fireEvent.change(screen.getByLabelText('用户名'),{target:{value:'synthetic-user'}});
  fireEvent.change(screen.getByLabelText('密码'),{target:{value:'synthetic-secret'}});
  fireEvent.click(screen.getByRole('button',{name:'保 存'}));
  await waitFor(()=>expect(submit).toHaveBeenCalledTimes(1));
  await waitFor(()=>expect(screen.getByText('保存失败，输入已保留，请检查后重试。')).toBeInTheDocument());
  expect(screen.getByLabelText('密码')).toHaveValue('synthetic-secret');
  view.rerender(<App><CredentialEditor open={false} onClose={close} onSaved={vi.fn()} onSubmit={submit}/></App>);
  view.rerender(<App><CredentialEditor open onClose={close} onSaved={vi.fn()} onSubmit={submit}/></App>);
  await waitFor(()=>expect(screen.getByLabelText('密码')).toHaveValue(''));
  expect(storage.mock.calls.flat().join(' ')).not.toContain('synthetic-secret');storage.mockRestore();
 });
 it('submits an explicit nested signing discriminator and shows the actual private JWT algorithm',async()=>{
  const submit=vi.fn().mockResolvedValue(undefined);const user=userEvent.setup();
  render(<App><CredentialEditor open onClose={vi.fn()} onSaved={vi.fn()} onSubmit={submit}/></App>);
  fireEvent.change(screen.getByLabelText('凭据编码'),{target:{value:'jwt-client'}});fireEvent.change(screen.getByLabelText('名称'),{target:{value:'JWT client'}});
  await user.click(screen.getByRole('combobox',{name:'材料类型'}));await user.click(await screen.findByText('OAuth2 客户端',{exact:true}));
  await user.click(screen.getByRole('combobox',{name:'客户端认证'}));await user.click(await screen.findByText('PRIVATE_KEY_JWT',{exact:true}));
  expect(screen.getByText('RSA_PKCS8',{exact:true})).toBeInTheDocument();
  await user.click(screen.getByLabelText('私钥算法'));
  expect(await screen.findByText('EC_PKCS8', { exact: true, selector: '.ant-select-item-option-content' })).toBeInTheDocument();
  expect(screen.queryByText('NATIVE_HMAC_SHA256', { exact: true })).not.toBeInTheDocument();
  await user.keyboard('{Escape}');
  fireEvent.change(screen.getByLabelText('客户端私钥'),{target:{value:'synthetic-test-key'}});fireEvent.click(screen.getByRole('button',{name:'保 存'}));
  await waitFor(()=>expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0][0].material).toEqual({kind:'OAUTH2_CLIENT',authentication:'PRIVATE_KEY_JWT',clientSecret:undefined,privateKey:{kind:'SIGNING_KEY',algorithm:'RSA_PKCS8',key:'synthetic-test-key'}});
 });

 it('submits native HMAC as a signing key', async () => {
  const submit = vi.fn().mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(<App><CredentialEditor open onClose={vi.fn()} onSaved={vi.fn()} onSubmit={submit}/></App>);
  fireEvent.change(screen.getByLabelText('凭据编码'), { target: { value: 'native-signing' } });
  fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'Native signing' } });
  await user.click(screen.getByRole('combobox', { name: '材料类型' }));
  await user.click(await screen.findByText('签名密钥', { exact: true }));
  await user.click(screen.getByLabelText('签名算法'));
  await user.click(await screen.findByText('NATIVE_HMAC_SHA256', { exact: true, selector: '.ant-select-item-option-content' }));
  fireEvent.change(screen.getByLabelText('签名密钥'), { target: { value: 'c3ludGhldGlj' } });
  fireEvent.click(screen.getByRole('button', { name: '保 存' }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0][0].material).toEqual({ kind: 'SIGNING_KEY', algorithm: 'NATIVE_HMAC_SHA256', key: 'c3ludGhldGlj' });

 });
 it('accepts only a 32-byte Base64 AES key and masks the input', async () => {
  const submit = vi.fn().mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(<App><CredentialEditor open scope="platform" onClose={vi.fn()} onSaved={vi.fn()} onSubmit={submit}/></App>);
  fireEvent.change(screen.getByLabelText('凭据编码'), { target: { value: 'aes-fixture' } });
  fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'AES fixture' } });
  await user.click(screen.getByRole('combobox', { name: '材料类型' }));
  await user.click(await screen.findByText('AES-256-GCM 密钥', { exact: true, selector: '.ant-select-item-option-content' }));
  const input = screen.getByLabelText('AES 密钥（Base64）');
  expect(input).toHaveAttribute('type', 'password');
  fireEvent.change(input, { target: { value: 'invalid-key' } });
  fireEvent.click(screen.getByRole('button', { name: '保 存' }));
  expect(await screen.findByText('请输入编码前为 32 字节的 Base64 密钥')).toBeInTheDocument();
  expect(submit).not.toHaveBeenCalled();
  const keyBase64 = 'A'.repeat(43) + '=';
  fireEvent.change(input, { target: { value: keyBase64 } });
  fireEvent.click(screen.getByRole('button', { name: '保 存' }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0][0].material).toEqual({ kind: 'AES_256_GCM_KEY', keyBase64 });
 });
 it('requires a matching STS token and expiry and clears the cloud inputs when switching material', async () => {
  const submit = vi.fn().mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(<App><CredentialEditor open onClose={vi.fn()} onSaved={vi.fn()} onSubmit={submit}/></App>);
  fireEvent.change(screen.getByLabelText('凭据编码'), { target: { value: 'cloud-fixture' } });
  fireEvent.change(screen.getByLabelText('名称'), { target: { value: 'Cloud fixture' } });
  const selectKind = async (kind: string) => {
   await user.click(screen.getByRole('combobox', { name: '材料类型' }));
   await user.click(await screen.findByText(kind, { exact: true, selector: '.ant-select-item-option-content' }));
  };
  await selectKind('云服务 Access Key');
  await user.click(screen.getByRole('combobox', { name: '云厂商' }));
  await user.click(await screen.findByText('ALIYUN', { exact: true, selector: '.ant-select-item-option-content' }));
  fireEvent.change(screen.getByLabelText('Access Key ID'), { target: { value: 'synthetic-cloud-id' } });
  fireEvent.change(screen.getByLabelText('Secret Access Key'), { target: { value: 'synthetic-cloud-secret' } });
  fireEvent.change(screen.getByLabelText('STS Session Token'), { target: { value: 'synthetic-sts' } });
  fireEvent.click(screen.getByRole('button', { name: '保 存' }));
  expect(await screen.findByText('请输入 STS 到期时间')).toBeInTheDocument();
  expect(submit).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText('STS 到期时间'), { target: { value: '2020-01-01T00:00:00Z' } });
  fireEvent.click(screen.getByRole('button', { name: '保 存' }));
  expect(await screen.findByText('到期时间必须晚于当前时间')).toBeInTheDocument();
  expect(submit).not.toHaveBeenCalled();
  const expiresAt = new Date(Date.now() + 86400000).toISOString();
  fireEvent.change(screen.getByLabelText('STS 到期时间'), { target: { value: expiresAt } });
  fireEvent.click(screen.getByRole('button', { name: '保 存' }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0][0].material).toEqual({kind:'CLOUD_ACCESS_KEY',vendor:'ALIYUN',
   accessKeyId:'synthetic-cloud-id',secretAccessKey:'synthetic-cloud-secret',
   sessionToken:'synthetic-sts',expiresAt});
  await selectKind('RocketMQ ACL');
  expect(screen.getByLabelText('Access Key')).toHaveValue('');
  expect(screen.getByLabelText('Secret Key')).toHaveValue('');
  await selectKind('云服务 Access Key');
  expect(screen.getByLabelText('Access Key ID')).toHaveValue('');
  expect(screen.getByLabelText('Secret Access Key')).toHaveValue('');
  expect(screen.getByLabelText('STS Session Token')).toHaveValue('');
 });
});
