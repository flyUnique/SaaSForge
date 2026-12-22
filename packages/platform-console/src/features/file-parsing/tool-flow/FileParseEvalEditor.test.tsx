import { render, screen, fireEvent } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { FileParseEvalEditor } from './FileParseEvalEditor';
import type { FileParseExpressionProvider } from '../../../shared/api/fileParsingToolFlowApi';
const provider: FileParseExpressionProvider = {
  coordinates: {
    providerCode: 'AVIATOR',
    providerContractVersion: '1',
    dialectVersion: 'SAFE_V1'
  },
  securityProfileVersion: '1',
  engineArtifactVersion: '1',
  authoringProfile: {},
  capabilities: {
    supportedResultTypes: ['BOOLEAN'],
    deterministic: true,
    functions: [],
    implementation: {}
  }
};
describe('typed EVAL authoring', () => {
  it('offers only actual provider result types and keeps source text editable', () => {
    const change = vi.fn();
    render(
      <FileParseEvalEditor
        label="条件"
        value={{
          type: 'EVAL',
          definition: { ...provider.coordinates, source: 'ok' },
          resultType: 'BOOLEAN',
          inputs: {}
        }}
        providers={[provider]}
        onChange={change}
      />
    );
    fireEvent.change(screen.getByLabelText('条件 表达式'), {
      target: { value: 'ok && ready' }
    });
    expect(change.mock.calls[0][0].definition.source).toBe('ok && ready');
    expect(screen.getByText('BOOLEAN')).toBeInTheDocument();
    expect(screen.queryByText('NUMBER')).not.toBeInTheDocument();
    expect(screen.queryByText('STRING')).not.toBeInTheDocument();
  });
  it('marks a missing provider or incompatible result type invalid', () => {
    const valid = vi.fn();
    render(
      <FileParseEvalEditor
        label="条件"
        value={{
          type: 'EVAL',
          definition: { ...provider.coordinates, source: 'ok' },
          resultType: 'NUMBER',
          inputs: {}
        }}
        providers={[provider]}
        onChange={vi.fn()}
        onValidityChange={valid}
      />
    );
    expect(screen.getByRole('alert')).toHaveTextContent('不支持');
    expect(valid).toHaveBeenLastCalledWith(false);
  });
});
