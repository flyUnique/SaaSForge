import type { MetadataIdentity, MetadataRevision } from '../../entities/metadata-change/types';
import { listDocumentTemplates } from '../../shared/api/documentTemplateApi';
import { getMetadataRevision, listMetadataVersions } from '../../shared/api/metadataChangeApi';
import { DEFAULT_PAGE_SIZE } from '../../shared/api/pageTypes';
import { documentResourceCode } from '../document-template/documentCode';
import type { ReleaseResourceAdapter, ReleaseResourceOption } from './releaseResourceAdapters';

function identity(item: ReleaseResourceOption): MetadataIdentity {
  if (item.metadataScope !== 'APP' || !item.appId) throw new Error('缺少文档模板所属应用');
  return { scope: 'APP', appId: item.appId, resourceType: 'DOCUMENT_TEMPLATE', resourceKey: item.id };
}

function publishedVersion(row: MetadataRevision) {
  return row.lifecycle === 'PUBLISHED' ? [{ id: row.id, label: `修订 ${row.versionNo} · ${row.id}` }] : [];
}

// A document code can identify multiple business versions. Use the same App library and
// revision IDs as the document editor, then send the compound identity to the exporter.
export const documentReleaseSource: Pick<ReleaseResourceAdapter, 'loadResources' | 'loadVersions' | 'loadExactVersion'> = {
  async loadResources(pageNo, keyword, signal) {
    const query = keyword?.trim().toLowerCase();
    const templates = await listDocumentTemplates(signal);
    const matches = templates.flatMap(({ id, appId, templateCode, templateVersion, templateName }) => {
      const code = documentResourceCode(templateCode, templateVersion);
      const displayCode = `${templateCode} / ${templateVersion}`;
      if (query && ![templateName, displayCode, code].some(value => value.toLowerCase().includes(query))) return [];
      return [{ id, code, label: templateName, displayCode, metadataScope: 'APP' as const, appId }];
    });
    const pageSize = DEFAULT_PAGE_SIZE;
    const total = matches.length;
    const end = pageNo * pageSize;
    return { pageNo, pageSize, total, totalPages: Math.ceil(total / pageSize), hasNext: end < total, items: matches.slice(end - pageSize, end) };
  },
  async loadVersions(resource, pageNo, signal) {
    const page = await listMetadataVersions(identity(resource), { pageNo, pageSize: DEFAULT_PAGE_SIZE }, signal);
    return { ...page, items: page.items.flatMap(publishedVersion) };
  },
  async loadExactVersion(resource, id, signal) {
    return publishedVersion(await getMetadataRevision(identity(resource), id, signal))[0];
  }
};
