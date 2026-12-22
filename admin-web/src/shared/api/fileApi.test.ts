import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { createFileAccessUrl, directUploadFile, getFileByCode, listFilesByBizRef } from './fileApi';
import { pauseAuthenticatedRequests, StaleAuthSessionError } from './httpClient';

describe('fileApi', () => {
  it('shares the single session gate for file upload after a tenant switch', async () => {
    setAuthSession({ accessToken: 'old-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'old-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const resume = pauseAuthenticatedRequests();
    const fetchMock = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: fileAssetResponse() }) });
    vi.stubGlobal('fetch', fetchMock);
    const pending = directUploadFile(new File(['x'], 'x.png'), { filePurpose: 'TEST', bizType: 'TEST', bizId: 'external', bizRole: 'SOURCE' });
    const assertion = expect(pending).rejects.toBeInstanceOf(StaleAuthSessionError);
    setAuthSession({ accessToken: 'new-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'new-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9002' });
    resume();
    await assertion;
    expect(fetchMock).not.toHaveBeenCalled();
  });
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('directly uploads a file through multipart form data', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: fileAssetResponse()
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const asset = await directUploadFile(new File(['cover'], 'cover.png', { type: 'image/png' }), {
      filePurpose: 'CATALOG_PRODUCT_IMAGE',
      bizType: 'CATALOG_SERVICE_ITEM',
      bizId: 'draft',
      bizRole: 'COVER_IMAGE',
      visibility: 'PUBLIC',
      sensitivityLevel: 'NORMAL'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/files/direct-upload',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({
          Authorization: 'Bearer access-token'
        }),
        body: expect.any(FormData)
      })
    );
    const body = fetchMock.mock.calls[0][1].body as FormData;
    expect(body.get('filePurpose')).toBe('CATALOG_PRODUCT_IMAGE');
    expect(body.get('bizType')).toBe('CATALOG_SERVICE_ITEM');
    expect(body.get('bizId')).toBe('draft');
    expect(body.get('bizRole')).toBe('COVER_IMAGE');
    expect(asset.fileCode).toBe('file_product_cover');
  });

  it('creates a preview access url for an existing file', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: fileAccessUrlResponse()
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const accessUrl = await createFileAccessUrl('file_existing_cover', {
      action: 'PREVIEW',
      bizType: 'CATALOG_SERVICE_ITEM',
      bizId: '9101'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/files/file_existing_cover/access-urls',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          action: 'PREVIEW',
          bizType: 'CATALOG_SERVICE_ITEM',
          bizId: '9101'
        }),
        headers: expect.objectContaining({
          Authorization: 'Bearer access-token'
        })
      })
    );
    expect(accessUrl.url).toBe('https://files.example/cover.png');
  });

  it('passes an abort signal when creating a file access url', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: fileAccessUrlResponse()
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const signal = new AbortController().signal;

    await createFileAccessUrl('file_existing_cover', {
      action: 'PREVIEW',
      bizType: 'CONTRACT_TEMPLATE_PREVIEW',
      bizId: 'ctpa-' + 'a'.repeat(64)
    }, signal);

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/files/file_existing_cover/access-urls',
      expect.objectContaining({ signal })
    );
  });

  it('loads a file by code', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: fileAssetResponse({ fileCode: 'FILE_EMAIL_LOGO', originalFilename: 'logo.png' })
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const file = await getFileByCode('FILE_EMAIL_LOGO');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/files/FILE_EMAIL_LOGO',
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({
          Authorization: 'Bearer access-token'
        })
      })
    );
    expect(file.fileCode).toBe('FILE_EMAIL_LOGO');
    expect(file.originalFilename).toBe('logo.png');
  });

  it('lists files by business reference and role', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: [
          fileAssetResponse({ fileCode: 'FILE_GUIDE', originalFilename: 'guide.pdf' })
        ]
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const files = await listFilesByBizRef({
      bizType: 'message_template',
      bizId: '1002',
      bizRole: 'email_attachment'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/files?bizType=message_template&bizId=1002&bizRole=email_attachment',
      expect.objectContaining({ method: 'GET' })
    );
    expect(files).toHaveLength(1);
    expect(files[0].fileCode).toBe('FILE_GUIDE');
  });
});

function fileAssetResponse(overrides: Record<string, unknown> = {}) {
  return {
    fileCode: 'file_product_cover',
    originalFilename: 'cover.png',
    contentType: 'image/png',
    extension: 'png',
    sizeBytes: '1024',
    uploadMode: 'DIRECT',
    status: 'AVAILABLE',
    sensitivityLevel: 'NORMAL',
    createdAt: '2026-07-14T08:00:00Z',
    updatedAt: '2026-07-14T08:00:00Z',
    ...overrides
  };
}

function fileAccessUrlResponse() {
  return {
    fileCode: 'file_existing_cover',
    action: 'PREVIEW',
    url: 'https://files.example/cover.png',
    method: 'GET',
    headers: {},
    expiresAt: '2026-07-14T08:05:00Z',
    contentType: 'image/png',
    filename: 'cover.png'
  };
}
