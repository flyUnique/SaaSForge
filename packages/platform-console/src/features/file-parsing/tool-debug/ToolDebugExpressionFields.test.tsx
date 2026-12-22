import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import type { FileParsingToolDebugApi } from '../../../shared/api/fileParsingToolDebugApi';
import type { FileParseExpressionProvider } from '../../../shared/api/fileParsingToolFlowApi';
import { ToolDebugExpressionFields } from './ToolDebugExpressionFields';

const provider = (providerCode: string, supportedResultTypes: FileParseExpressionProvider['capabilities']['supportedResultTypes']): FileParseExpressionProvider => ({ coordinates: { providerCode, providerContractVersion: '1', dialectVersion: '2' }, securityProfileVersion: '1', engineArtifactVersion: '1', authoringProfile: {}, capabilities: { supportedResultTypes, deterministic: true, functions: [], implementation: {} } });
afterEach(cleanup);
it('limits current BOOLEAN output to compatible providers and cannot submit a numeric result', async () => {
  const onChange = vi.fn(), onValidityChange = vi.fn();
  const api = { expressionProviders: vi.fn().mockResolvedValue([provider('numeric-only', ['NUMBER']), provider('shared', ['BOOLEAN', 'NUMBER', 'STRING'])]) } as unknown as FileParsingToolDebugApi;
  renderWithDesign(<ToolDebugExpressionFields api={api} outputSchema={{ type: 'object', properties: { value: { type: 'boolean' } } }} disabled={false} onChange={onChange} onValidityChange={onValidityChange} onDirty={vi.fn()} />);
  await waitFor(() => expect(api.expressionProviders).toHaveBeenCalledTimes(1));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '表达式提供者' }));
  await screen.findByText('shared · 1 · 2');
  expect(screen.queryByText('numeric-only · 1 · 2')).not.toBeInTheDocument();
  await userEvent.click(screen.getByText('shared · 1 · 2'));
  fireEvent.change(screen.getByRole('textbox', { name: '表达式源码' }), { target: { value: 'amount > 0' } });
  await waitFor(() => expect(onValidityChange).toHaveBeenLastCalledWith(true));
  expect(onChange).toHaveBeenLastCalledWith('{"definition":{"providerCode":"shared","providerContractVersion":"1","dialectVersion":"2","source":"amount > 0"},"resultType":"BOOLEAN","inputSchema":{"type":"object","properties":{}}}');
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '表达式结果类型' }));
  expect(screen.queryByRole('option', { name: 'NUMBER' })).not.toBeInTheDocument();
  expect(screen.queryByRole('option', { name: 'STRING' })).not.toBeInTheDocument();
});

it.each([{}, { type: 'object', properties: { value: { type: 'integer' } } }, { type: 'object', properties: { value: { type: ['boolean', 'number'] } } }])('fails closed for an absent or unsupported exact scalar output schema: %j', async outputSchema => {
  const onChange = vi.fn(), onValidityChange = vi.fn();
  const api = { expressionProviders: vi.fn().mockResolvedValue([provider('shared', ['BOOLEAN', 'NUMBER', 'STRING'])]) } as unknown as FileParsingToolDebugApi;
  renderWithDesign(<ToolDebugExpressionFields api={api} outputSchema={outputSchema} disabled={false} onChange={onChange} onValidityChange={onValidityChange} onDirty={vi.fn()} />);
  await screen.findByText('工具未声明可用的表达式结果类型');
  expect(screen.getByRole('combobox', { name: '表达式提供者' })).toBeDisabled();
  expect(screen.getByRole('combobox', { name: '表达式结果类型' })).toBeDisabled();
  fireEvent.change(screen.getByRole('textbox', { name: '表达式源码' }), { target: { value: 'true' } });
  expect(onValidityChange).toHaveBeenLastCalledWith(false);
  expect(onChange).not.toHaveBeenCalled();
});
