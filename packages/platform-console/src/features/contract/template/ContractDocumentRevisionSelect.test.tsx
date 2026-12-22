import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ContractDocumentRevisionSelect } from './ContractDocumentRevisionSelect';

const documents = [{ documentTemplateId: '2098227000000000001', documentRevisionId: '2098227000000000003',
  templateCode: 'DOC', templateName: 'Service', templateVersion: '1', templateType: 'DOCX_TEXT', placeholders: [],
  mappings: [{ documentMappingId: '2098227000000000004', mappingCode: 'default', mappingName: 'Default' }] }];

describe('ContractDocumentRevisionSelect', () => {
  afterEach(cleanup);
  it('keeps a historical pin selected even after the catalog head changes', () => {
    const onReferenceChange = vi.fn();
    render(<ContractDocumentRevisionSelect value="2098227000000000002" documents={documents} onReferenceChange={onReferenceChange} />);
    expect(screen.getByText('已固定历史修订 2098227000000000002')).toBeInTheDocument();
    expect(onReferenceChange).not.toHaveBeenCalled();
  });
  it('shows the existing pin without inventing a replacement when no active document remains selectable', () => {
    const onReferenceChange = vi.fn();
    render(<ContractDocumentRevisionSelect value="2098227000000000002" documents={[]} onReferenceChange={onReferenceChange} />);
    expect(screen.getByText('已固定历史修订 2098227000000000002')).toBeInTheDocument();
    expect(onReferenceChange).not.toHaveBeenCalled();
  });
  it('changes template, revision and mapping only after an explicit published-version selection', () => {
    const onReferenceChange = vi.fn();
    render(<ContractDocumentRevisionSelect value="2098227000000000002" documents={documents} onReferenceChange={onReferenceChange} />);
    fireEvent.mouseDown(screen.getByRole('combobox'));
    fireEvent.click(screen.getByText('Service / 1 · 修订 2098227000000000003'));
    expect(onReferenceChange).toHaveBeenCalledWith({ documentTemplateId: '2098227000000000001',
      documentRevisionId: '2098227000000000003', documentMappingId: '2098227000000000004' });
  });
});
