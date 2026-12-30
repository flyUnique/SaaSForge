import { afterEach, expect, it, vi } from 'vitest';
import * as documents from '../../shared/api/documentTemplateApi';
import * as history from '../../shared/api/metadataChangeApi';
import type { MetadataRevision } from '../../entities/metadata-change/types';
import { releaseResourceAdapter, releaseRootSummary } from './releaseResourceAdapters';

const type = 'DOCUMENT_TEMPLATE';
const adapter = () => releaseResourceAdapter(type, 'APP');
function template(id: string, templateVersion: string): documents.DocumentTemplate {
  return {
    id, appId: '21', templateCode: 'DOC', templateVersion, templateName: '申请表',
    templateType: 'DOCX_TEXT', sourceType: 'FILE_ASSET', contentType: 'application/octet-stream',
    checksumSha256: 'a'.repeat(64), status: 'ACTIVE', configPayload: {}, versionNo: '4', draftRevisionId: null,
    publishedRevisionId: '8', currentFile: null, mappings: []
  };
}

afterEach(() => { vi.restoreAllMocks(); });

it('keeps the business version in the release key and uses the exact App template ID for revision reads', async () => {
  const signal = new AbortController().signal;
  const list = vi.spyOn(documents, 'listDocumentTemplates').mockResolvedValue([template('15', 'v1'), template('16', '二:稿/🙂')]);
  const source = adapter();
  const page = await source.loadResources(1, 'doc', signal);
  expect(list).toHaveBeenCalledWith(signal);
  expect(page.items.map(item => item.code)).toEqual(['3:DOC2:v1;', '3:DOC6:二:稿/🙂;']);
  const selected = page.items[1];
  const identity = { scope: 'APP' as const, resourceType: type, resourceKey: '16', appId: '21' };
  const published: MetadataRevision = { identity, id: '8', versionNo: '12', current: false, canRestore: false, lifecycle: 'PUBLISHED' };
  const draft = { ...published, id: '9', lifecycle: 'DRAFT', current: true };
  const revisions = vi.spyOn(history, 'listMetadataVersions').mockResolvedValue({
    items: [draft, published, { ...published, id: '7', lifecycle: 'HISTORICAL' }], total: 23, pageNo: 2, pageSize: 20, totalPages: 2, hasNext: false
  });
  const expected = { id: '8', label: '修订 12 · 8' };
  expect(await source.loadVersions(selected, 2, signal)).toMatchObject({ items: [expected], pageNo: 2, total: 23 });
  expect(revisions).toHaveBeenCalledWith(identity, { pageNo: 2, pageSize: 20 }, signal);
  const get = vi.spyOn(history, 'getMetadataRevision').mockResolvedValueOnce(draft).mockResolvedValueOnce(published);
  expect(await source.loadExactVersion(selected, '9', signal)).toBeUndefined();
  expect(await source.loadExactVersion(selected, '8', signal)).toEqual(expected);
  expect(get).toHaveBeenLastCalledWith(identity, '8', signal);
  expect(releaseRootSummary({ resourceType: type, resourceCode: selected.code, version: '12' })).toBe('DOC / 二:稿/🙂 · 文档模板 · 12');
});

it('filters document names, codes and business versions before paging without merging identical codes', async () => {
  vi.spyOn(documents, 'listDocumentTemplates').mockResolvedValue(Array.from({ length: 23 }, (_, index) => template(String(index + 1), 'v' + index)));
  const source = adapter();
  expect(await source.loadResources(1, '申请表')).toMatchObject({ total: 23, hasNext: true, totalPages: 2 });
  expect((await source.loadResources(2, 'DOC')).items.map(item => item.id)).toEqual(['21', '22', '23']);
  expect((await source.loadResources(1, 'v22')).items.map(item => item.id)).toEqual(['23']);
  expect((await source.loadResources(1, '3:DOC3:v20;')).items.map(item => item.id)).toEqual(['21']);
});
