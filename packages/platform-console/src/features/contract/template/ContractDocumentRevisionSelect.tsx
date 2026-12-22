import { Select } from 'antd';
import type { ContractDocumentOptionCatalog } from '../../../entities/contract/types';

type Props = {
  id?: string;
  documents: ContractDocumentOptionCatalog['documents'];
  value?: string;
  onChange?: (revisionId: string) => void;
  onReferenceChange: (reference: { documentTemplateId: string; documentRevisionId: string; documentMappingId?: string }) => void;
};

export function ContractDocumentRevisionSelect({ id, documents, value, onChange, onReferenceChange }: Props) {
  return <Select id={id} aria-label="文档发布版本" showSearch optionFilterProp="label" value={value} style={{ width: 320, maxWidth: '100%' }}
    onChange={(revisionId: string) => {
      const document = documents.find((item) => item.documentRevisionId === revisionId);
      if (!document) return;
      onChange?.(revisionId);
      onReferenceChange({ documentTemplateId: document.documentTemplateId, documentRevisionId: revisionId,
        documentMappingId: document.mappings[0]?.documentMappingId });
    }} options={[
      ...documents.map((item) => ({ value: item.documentRevisionId,
        label: `${item.templateName} / ${item.templateVersion} · 修订 ${item.documentRevisionId}` })),
      ...(value && !documents.some((item) => item.documentRevisionId === value)
        ? [{ value, label: `已固定历史修订 ${value}` }] : [])
    ]} />;
}
