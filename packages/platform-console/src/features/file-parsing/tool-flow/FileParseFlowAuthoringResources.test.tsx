import { act, render, screen, waitFor } from '@testing-library/react';
import { useEffect } from 'react';
import { beforeEach, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from '../../../shared/api/authSessionStorage';
import * as api from '../../../shared/api/fileParsingToolFlowApi';
import {
  FileParseFlowAuthoringResourcesProvider,
  useFileParseFlowAuthoringResources
} from './FileParseFlowAuthoringResources';

vi.mock('../../../shared/api/fileParsingToolFlowApi', () => ({
  listFileParseFlowStageSchemas: vi.fn(),
  listFileParseExpressionProviders: vi.fn()
}));

const session = {
  accessToken: 'controlled', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
  refreshToken: 'fixture', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001'
};
const schema = (code: string): api.FileParseFlowStageSchema => ({
  code, stage: 'EXTRACT', version: '1', implementationDigest: 'a'.repeat(64),
  input: { schema: { type: 'object' } }, output: { schema: {} }
});

function Consumer() {
  const resources = useFileParseFlowAuthoringResources();
  const request = resources?.request;
  useEffect(() => { request?.(); }, [request]);
  return <div>{resources?.schemas.data?.map(item => <span key={item.code}>{item.code}</span>)}{resources?.providers.error}</div>;
}

beforeEach(() => {
  vi.resetAllMocks();
  clearAuthSession();
  setAuthSession(session);
  vi.mocked(api.listFileParseFlowStageSchemas).mockResolvedValue([schema('current-schema')]);
  vi.mocked(api.listFileParseExpressionProviders).mockResolvedValue([]);
});

it('retains successful catalogs when one stage leaves and another stage demands them', async () => {
  const view = (open: boolean) => <FileParseFlowAuthoringResourcesProvider>{open && <Consumer />}</FileParseFlowAuthoringResourcesProvider>;
  const { rerender, unmount } = render(view(true));
  await screen.findByText('current-schema');
  rerender(view(false));
  rerender(view(true));
  await screen.findByText('current-schema');
  expect(api.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(1);
  expect(api.listFileParseExpressionProviders).toHaveBeenCalledTimes(1);
  const signal = vi.mocked(api.listFileParseFlowStageSchemas).mock.calls[0]![0]!;
  expect(signal.aborted).toBe(false);
  unmount();
  expect(signal.aborted).toBe(true);
});

it('keeps independently mounted editors separate even within one authenticated session', async () => {
  render(<>
    <FileParseFlowAuthoringResourcesProvider><Consumer /></FileParseFlowAuthoringResourcesProvider>
    <FileParseFlowAuthoringResourcesProvider><Consumer /></FileParseFlowAuthoringResourcesProvider>
  </>);
  expect(await screen.findAllByText('current-schema')).toHaveLength(2);
  expect(api.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(2);
  expect(api.listFileParseExpressionProviders).toHaveBeenCalledTimes(2);
});

it.each(['session', 'trusted permission owner'] as const)('aborts old catalogs and discards late results after replacing the %s', async (replacement) => {
  let finishSchemas!: (value: api.FileParseFlowStageSchema[]) => void;
  let failProviders!: (error: Error) => void;
  vi.mocked(api.listFileParseFlowStageSchemas).mockImplementationOnce(() => new Promise<api.FileParseFlowStageSchema[]>(resolve => { finishSchemas = resolve; }));
  vi.mocked(api.listFileParseExpressionProviders).mockImplementationOnce(() => new Promise<api.FileParseExpressionProvider[]>((_, reject) => { failProviders = reject; }));
  const view = (owner: string) => <FileParseFlowAuthoringResourcesProvider key={owner}><Consumer /></FileParseFlowAuthoringResourcesProvider>;
  const { rerender } = render(view('app-a/tenant-a/user-1/read-write'));
  await waitFor(() => expect(api.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(1));
  const oldSchemasSignal = vi.mocked(api.listFileParseFlowStageSchemas).mock.calls[0]![0]!;
  const oldProvidersSignal = vi.mocked(api.listFileParseExpressionProviders).mock.calls[0]![0]!;
  if (replacement === 'session') act(() => { setAuthSession({ ...session, sessionId: '9002' }); });
  else rerender(view('app-a/tenant-a/user-1/read-only'));
  await screen.findByText('current-schema');
  expect(oldSchemasSignal.aborted).toBe(true);
  expect(oldProvidersSignal.aborted).toBe(true);
  expect(api.listFileParseFlowStageSchemas).toHaveBeenCalledTimes(2);
  expect(api.listFileParseExpressionProviders).toHaveBeenCalledTimes(2);
  await act(async () => { finishSchemas([schema('old-private-schema')]); failProviders(new Error('old private failure')); });
  expect(screen.queryByText('old-private-schema')).not.toBeInTheDocument();
  expect(screen.queryByText('old private failure')).not.toBeInTheDocument();
});
