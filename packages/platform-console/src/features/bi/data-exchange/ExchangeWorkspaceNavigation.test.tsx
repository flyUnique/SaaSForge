import { cleanup, fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ExchangeWorkspaceNavigation, exchangeReturnPath, useExchangeWorkspaceNavigation } from './ExchangeWorkspaceNavigation';

afterEach(cleanup);
it('retains the exact saved version and original Query source when opening a full workspace', () => {
  function Entry() {
    const navigation = useExchangeWorkspaceNavigation();
    const location = useLocation();
    return <><button onClick={() => navigation?.open('query', { id: '9007199254740993', queryCode: 'summary', metadataScope: 'TENANT', tenantId: '9', enabled: true }, '9007199254740995')}>完整工作区</button><output>{`${location.pathname}${location.search}`}</output></>;
  }
  renderWithDesign(<MemoryRouter initialEntries={['/platform/bi/data-exchange?tab=queries&queryPage=4']}><ExchangeWorkspaceNavigation><Entry /></ExchangeWorkspaceNavigation></MemoryRouter>);
  fireEvent.click(screen.getByRole('button', { name: '完整工作区' }));
  const result = new URL(screen.getByRole('status').textContent!, 'https://saasforge.invalid');
  expect(result.pathname).toBe('/platform/bi/data-exchange/queries/9007199254740993');
  expect(result.searchParams.get('version')).toBe('9007199254740995');
  expect(result.searchParams.get('code')).toBe('summary');
  expect(result.searchParams.get('scope')).toBe('TENANT');
  expect(result.searchParams.get('returnTo')).toBe('/platform/bi/data-exchange?tab=queries&queryPage=4');
});
it('keeps return navigation within the actual Exchange list route', () => {
  const source = '/platform/bi/data-exchange?tab=templates&templatePage=3&templateKeyword=demo';
  expect(exchangeReturnPath(source, 'template')).toBe(source);
  expect(exchangeReturnPath('https://outside.example/', 'query')).toBe('/platform/bi/data-exchange');
  expect(exchangeReturnPath('/platform/another-resource', 'source')).toBe('/platform/bi/data-exchange?tab=data-sources');
  expect(exchangeReturnPath(null, 'template')).toBe('/platform/bi/data-exchange?tab=templates');
  expect(exchangeReturnPath(null, 'source')).toBe('/platform/bi/data-exchange?tab=data-sources');
});
