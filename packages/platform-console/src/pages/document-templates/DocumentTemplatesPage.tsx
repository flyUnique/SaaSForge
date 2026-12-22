import { DocumentTemplateLibraryPanel } from '../../features/document-template/DocumentTemplateLibraryPanel';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';

const DOCUMENT_TEMPLATE_READ_PERMISSION = 'document:template:read';

export function DocumentTemplatesPage() {
  return (
    <PermissionGate permissions={[DOCUMENT_TEMPLATE_READ_PERMISSION]}>
      {allowed => allowed ? <DocumentTemplateLibraryPanel /> : <ConsolePageHeader title="文档模板" />}
    </PermissionGate>
  );
}
