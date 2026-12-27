import { App } from 'antd';
import { act, fireEvent, render, screen, waitFor, cleanup } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { OAuthCredentialPanel } from './OAuthCredentialPanel';
import * as api from '../../shared/api/credentialApi';
const state=vi.hoisted(()=>({permissions:true}));
vi.mock('../auth/AuthProvider',()=>({useAuth:()=>({sessionVersion:'one'})}));
vi.mock('../permissions/usePermission',()=>({usePermission:()=>state.permissions}));
vi.mock('../../shared/api/credentialApi',()=>({getOAuthRegistration:vi.fn(),listCredentialConnections:vi.fn(),startCredentialAuthorization:vi.fn(),credentialAuthorizationStatus:vi.fn(),createCredentialConnection:vi.fn(),revokeCredentialConnection:vi.fn(),saveOAuthRegistration:vi.fn(),bindOAuthTls:vi.fn()}));
const credential={id:'41',code:'client',name:'Client',kind:'OAUTH2_CLIENT' as const,status:'ACTIVE' as const,currentVersion:'1',policyGeneration:'1',versionNo:'0',createdAt:'now',updatedAt:'now'};
const configuration={issuer:'https://as.example',clientId:'synthetic',grantType:'AUTHORIZATION_CODE' as const,clientAuthentication:'NONE' as const,endpoints:{token:'https://as.example/token',authorization:'https://as.example/authorize'},allowedScopes:['read'],allowedAudiences:[],tokenPolicy:{timeoutSeconds:10,maximumResponseBytes:65536,allowPrivateNetwork:false,certificateBoundAccessTokens:false},authorizationPolicy:{responseMode:'QUERY' as const,supportsIssuerParameter:false,audienceParameter:'NONE' as const,parameters:{}}};
afterEach(()=>{cleanup();vi.clearAllMocks();vi.unstubAllGlobals();});
it('keeps a safe authorization link when popup is blocked and stops on durable success',async()=>{
 vi.mocked(api.getOAuthRegistration).mockResolvedValue({id:'42',versionNo:'0',policyGeneration:'1',configuration});
 vi.mocked(api.listCredentialConnections).mockResolvedValue([{id:'43',credentialId:'41',code:'primary',status:'PENDING_AUTHORIZATION',generation:'1',versionNo:'0',consentScopes:['read'],consentAudiences:[]}]);
 vi.mocked(api.startCredentialAuthorization).mockResolvedValue({attemptId:'44',authorizationUrl:'https://as.example/authorize?state=synthetic',expiresAt:'2099-01-01T00:00:00Z'});
 vi.mocked(api.credentialAuthorizationStatus).mockResolvedValue({attemptId:'44',connectionId:'43',status:'SUCCEEDED',expiresAt:'2099-01-01T00:00:00Z'});
 vi.spyOn(window,'open').mockReturnValue(null);
 render(<App><OAuthCredentialPanel credential={credential} onChanged={vi.fn()}/></App>);
 await waitFor(()=>expect(screen.getByLabelText('Client ID')).toHaveValue('synthetic'));
 fireEvent.change(screen.getByLabelText('Client ID'),{target:{value:'unsaved-public-config'}});
 fireEvent.click(await screen.findByRole('tab',{name:'授权连接'}));
 expect(screen.queryByRole('textbox',{name:'授权 Scope（空格分隔）'})).not.toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:/创建授权连接/}));
 expect(screen.getByRole('textbox',{name:'授权 Scope（空格分隔）'})).toBeInTheDocument();
 let finish!:(value:Awaited<ReturnType<typeof api.createCredentialConnection>>)=>void;
 vi.mocked(api.createCredentialConnection).mockImplementation(()=>new Promise<Awaited<ReturnType<typeof api.createCredentialConnection>>>(resolve=>{finish=resolve;}));
 fireEvent.change(screen.getByRole('textbox',{name:/连接编码/}),{target:{value:'second'}});
 const create=screen.getByRole('button',{name:'创建连接'});create.focus();fireEvent.click(create);
 await waitFor(()=>expect(create).toBeDisabled());
 await act(async()=>finish({id:'45',credentialId:'41',code:'second',status:'PENDING_AUTHORIZATION',generation:'1',versionNo:'0',consentScopes:[],consentAudiences:[]}));
 await waitFor(()=>expect(screen.getByRole('button',{name:'刷新 OAuth 状态'})).toHaveFocus());
 fireEvent.click(await screen.findByRole('button',{name:'开始授权'}));
 expect(await screen.findByRole('link',{name:'打开授权页面'})).toHaveAttribute('href','https://as.example/authorize?state=synthetic');
 await waitFor(()=>expect(screen.getByText('当前授权：已授权')).toBeInTheDocument(),{timeout:4000});
 expect(screen.queryByRole('link',{name:'打开授权页面'})).not.toBeInTheDocument();
 fireEvent.click(screen.getByRole('tab',{name:'客户端配置'}));
 expect(screen.getByLabelText('Client ID')).toHaveValue('unsaved-public-config');
 const calls=vi.mocked(api.credentialAuthorizationStatus).mock.calls.length;
 await new Promise(resolve=>setTimeout(resolve,2200));expect(api.credentialAuthorizationStatus).toHaveBeenCalledTimes(calls);
});

it('refreshes connections without refilling an edited client form', async () => {
  vi.mocked(api.getOAuthRegistration).mockResolvedValue({ id: '42', versionNo: '0', policyGeneration: '1', configuration });
  vi.mocked(api.listCredentialConnections).mockResolvedValue([]);
  render(<App><OAuthCredentialPanel credential={credential} onChanged={vi.fn()} /></App>);
  const client = await screen.findByLabelText('Client ID');
  await waitFor(() => expect(client).toHaveValue('synthetic'));
  fireEvent.change(client, { target: { value: 'local edit' } });
  fireEvent.click(screen.getByRole('button', { name: '刷新 OAuth 状态' }));
  await waitFor(() => expect(api.listCredentialConnections).toHaveBeenCalledTimes(2));
  expect(client).toHaveValue('local edit');
  expect(api.getOAuthRegistration).toHaveBeenCalledTimes(1);
  const unload = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(unload);
  expect(unload.defaultPrevented).toBe(true);
});

it('retires authorization links and ignores late status responses after configuration changes', async () => {
 const original = { id:'42',versionNo:'0',policyGeneration:'1',configuration };
 const updated = { ...original,versionNo:'1',policyGeneration:'2',configuration:{ ...configuration,clientId:'new-client' } };
 const connection = { id:'43',credentialId:'41',code:'primary',status:'READY' as const,generation:'1',versionNo:'0',consentScopes:['read'],consentAudiences:[] };
 vi.mocked(api.getOAuthRegistration).mockResolvedValueOnce(original).mockResolvedValue(updated);
 vi.mocked(api.listCredentialConnections).mockResolvedValue([connection]);
 vi.mocked(api.saveOAuthRegistration).mockResolvedValue(updated);
 vi.mocked(api.startCredentialAuthorization).mockResolvedValue({attemptId:'44',authorizationUrl:'https://as.example/authorize',expiresAt:'2099-01-01T00:00:00Z'});
 let resolve!: (result: Awaited<ReturnType<typeof api.credentialAuthorizationStatus>>) => void;
 vi.mocked(api.credentialAuthorizationStatus).mockImplementation(() => new Promise<Awaited<ReturnType<typeof api.credentialAuthorizationStatus>>>(r=>{resolve=r;}));
 vi.spyOn(window,'open').mockReturnValue(null);
 render(<App><OAuthCredentialPanel credential={credential} onChanged={vi.fn()} /></App>);
 await waitFor(()=>expect(screen.getByLabelText('Client ID')).toHaveValue('synthetic'));
 fireEvent.click(screen.getByRole('tab',{name:'授权连接'}));
 fireEvent.click(await screen.findByRole('button',{name:'开始授权'}));
 expect(await screen.findByRole('link',{name:'打开授权页面'})).toBeInTheDocument();
 await waitFor(()=>expect(api.credentialAuthorizationStatus).toHaveBeenCalled(),{timeout:4000});
 vi.mocked(api.listCredentialConnections).mockResolvedValue([{...connection,status:'REAUTH_REQUIRED'}]);
 fireEvent.click(screen.getByRole('tab',{name:'客户端配置'}));
 fireEvent.change(screen.getByLabelText('Client ID'),{target:{value:'new-client'}});
 fireEvent.click(screen.getByRole('button',{name:'保存 OAuth 配置'}));
 await waitFor(()=>expect(api.saveOAuthRegistration).toHaveBeenCalledOnce());
 await act(async()=>resolve({attemptId:'44',connectionId:'43',status:'SUCCEEDED',expiresAt:'2099-01-01T00:00:00Z'}));
 fireEvent.click(screen.getByRole('tab',{name:'授权连接'}));
 expect(await screen.findByText('需要重新授权')).toBeVisible();
 expect(screen.queryByRole('link',{name:'打开授权页面'})).not.toBeInTheDocument();
 expect(screen.queryByText('当前授权：已授权')).not.toBeInTheDocument();
});

it('keeps unexposed authorization parameters while editing or clearing the visible ones', async () => {
  const parameters = { organization: 'console', max_age: '300', prompt: 'login', access_type: 'online' };
  const registration = {
    id: '42', versionNo: '0', policyGeneration: '1',
    configuration: { ...configuration, authorizationPolicy: { ...configuration.authorizationPolicy, parameters } }
  };
  vi.mocked(api.getOAuthRegistration).mockResolvedValue(registration);
  vi.mocked(api.listCredentialConnections).mockResolvedValue([]);
  vi.mocked(api.saveOAuthRegistration).mockResolvedValue(registration);
  render(<App><OAuthCredentialPanel credential={credential} onChanged={vi.fn()} /></App>);
  await waitFor(() => expect(screen.getByLabelText('Client ID')).toHaveValue('synthetic'));
  fireEvent.click(screen.getByText('Token、证书与回调设置'));
  fireEvent.change(screen.getByLabelText('access_type（可选）'), { target: { value: '' } });
  fireEvent.change(screen.getByLabelText('prompt（可选）'), { target: { value: 'consent' } });
  fireEvent.click(screen.getByRole('button', { name: '保存 OAuth 配置' }));
  await waitFor(() => expect(api.saveOAuthRegistration).toHaveBeenCalledOnce());
  expect(vi.mocked(api.saveOAuthRegistration).mock.calls[0][1].authorizationPolicy.parameters)
    .toEqual({ organization: 'console', max_age: '300', prompt: 'consent' });
  expect(parameters.access_type).toBe('online');
});
