import { cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { createFixtureState, fixtureResponse } from '../../../../../../scripts/frontend-rollout-fixture.mjs';
import { setAuthSession, clearAuthSession } from '../../../shared/api/authSessionStorage';
import { DatasetEditor } from '../dataset-editor/DatasetEditor';
import { DimensionEditor } from '../semantic-editor/DimensionEditor';
import { MetricEditor } from '../semantic-editor/MetricEditor';
import { ChartEditor } from '../chart-editor/ChartEditor';
import { DashboardDesigner } from '../dashboard-designer/DashboardDesigner';

beforeEach(() => {
  const NativeRequest = Request;
  // This router has no loaders; Node's Request and jsdom's AbortSignal use different realms.
  vi.stubGlobal('Request', class extends NativeRequest {
    constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
  });
  const state=createFixtureState();
  setAuthSession({accessToken:'fixture-editor',refreshToken:'fixture-refresh-editor',sessionId:'9001',accessTokenExpiresAt:'2099-01-01T00:00:00Z',refreshTokenExpiresAt:'2099-02-01T00:00:00Z'});
  vi.stubGlobal('fetch',vi.fn(async(path:string,options?:RequestInit)=>{
    const result=fixtureResponse(state,{path,authorization:'Bearer fixture-editor',method:options?.method,body:options?.body?JSON.parse(String(options.body)):{}});
    return {ok:result.status<400,status:result.status,headers:new Headers(),json:async()=>result.status<400?{success:true,data:result.data}:{success:false,code:result.code,message:result.message}};
  }));
});
afterEach(()=>{cleanup();clearAuthSession();vi.unstubAllGlobals();});
const permissions={canRead:true,canWrite:true,canPublish:true};

it.each([[DatasetEditor,'201'],[DimensionEditor,'211'],[MetricEditor,'221'],[ChartEditor,'231'],[DashboardDesigner,'241']] as const)(
  'protects unsaved editor input on route return',async(Editor,versionId)=>{
    function Page(){const navigate=useNavigate();return <><button onClick={()=>navigate('/list')}>返回目录</button><Editor embedded versionId={versionId} permissions={permissions}/></>;}
    const router=createMemoryRouter([{path:'/',element:<Page/>},{path:'/list',element:<p>资源目录</p>}]);
    const view=renderWithDesign(<RouterProvider router={router}/>);
    const field=await screen.findByRole('textbox',{name:Editor===DashboardDesigner?'Dashboard 名称':'名称'});
    await waitFor(()=>expect((field as HTMLInputElement).value).toContain('A ·'));
    await userEvent.clear(field);await userEvent.type(field,'未保存草稿');
    await userEvent.click(screen.getByRole('button',{name:'返回目录'}));
    expect(await screen.findByRole('button',{name:'继续编辑'})).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button',{name:'继续编辑'}));
    expect(router.state.location.pathname).toBe('/');
    expect(field).toHaveValue('未保存草稿');
    view.unmount();router.dispose();
  }
);
