import { longNumber as parseNumber } from './strictValues';
import { requestJson, requestMultipart } from './httpClient';

export type FileAsset = {
  fileCode: string;
  originalFilename: string;
  contentType: string;
  extension?: string;
  sizeBytes: number;
  checksumSha256?: string;
  uploadMode: 'DIRECT' | 'PRESIGNED';
  status: 'PENDING' | 'AVAILABLE' | 'DELETED';
  sensitivityLevel: 'NORMAL' | 'INTERNAL' | 'RESTRICTED';
  uploadExpiresAt?: string;
  createdAt: string;
  updatedAt: string;
};

export type DirectUploadOptions = {
  filePurpose: string;
  bizType: string;
  bizId: string;
  bizRole: string;
  visibility?: 'PUBLIC' | 'INTERNAL' | 'CUSTOMER' | 'EXTERNAL';
  sensitivityLevel?: 'NORMAL' | 'INTERNAL' | 'RESTRICTED';
};

export type FileAccessAction = 'PREVIEW' | 'DOWNLOAD';

export type FileAccessUrl = {
  fileCode: string;
  action: FileAccessAction;
  url: string;
  method: string;
  headers: Record<string, string>;
  expiresAt: string;
  contentType: string;
  filename: string;
};

export type FileAccessUrlOptions = {
  action?: FileAccessAction;
  bizType?: string;
  bizId?: string;
};

type RawFileAsset = {
  [K in keyof FileAsset]?: unknown;
};

type RawFileAccessUrl = {
  [K in keyof FileAccessUrl]?: unknown;
};

export async function directUploadFile(file: File, options: DirectUploadOptions, signal?: AbortSignal): Promise<FileAsset> {
  const formData = new FormData();
  formData.set('file', file);
  formData.set('filePurpose', options.filePurpose);
  formData.set('bizType', options.bizType);
  formData.set('bizId', options.bizId);
  formData.set('bizRole', options.bizRole);
  appendOptional(formData, 'visibility', options.visibility);
  appendOptional(formData, 'sensitivityLevel', options.sensitivityLevel);

  return parseFileAsset(await requestMultipart('/files/direct-upload', formData, { signal }));
}

export async function createFileAccessUrl(
  fileCode: string,
  options: FileAccessUrlOptions = {},
  signal?: AbortSignal
): Promise<FileAccessUrl> {
  return parseFileAccessUrl(await requestJson(`/files/${encodeURIComponent(fileCode)}/access-urls`, {
    method: 'POST',
    body: JSON.stringify({
      action: options.action ?? 'PREVIEW',
      bizType: options.bizType,
      bizId: options.bizId
    }),
    signal
  }));
}

export async function getFileByCode(fileCode: string, signal?: AbortSignal): Promise<FileAsset> {
  return parseFileAsset(await requestJson(`/files/${encodeURIComponent(fileCode)}`, { method: 'GET', signal }));
}

export type FileBizRefQuery = {
  bizType: string;
  bizId: string;
  bizRole?: string;
};

export async function listFilesByBizRef(query: FileBizRefQuery, signal?: AbortSignal): Promise<FileAsset[]> {
  const params = new URLSearchParams({
    bizType: query.bizType,
    bizId: query.bizId
  });
  if (query.bizRole) {
    params.set('bizRole', query.bizRole);
  }
  const payload = await requestJson<unknown>(`/files?${params.toString()}`, { method: 'GET', signal });
  if (!Array.isArray(payload)) {
    throw new Error('Invalid file asset');
  }
  return payload.map(parseFileAsset);
}

function appendOptional(formData: FormData, key: string, value?: string) {
  if (value) {
    formData.set(key, value);
  }
}

function parseFileAsset(value: unknown): FileAsset {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid file asset');
  }
  const raw = value as RawFileAsset;
  return {
    fileCode: parseString(raw.fileCode),
    originalFilename: parseString(raw.originalFilename),
    contentType: parseString(raw.contentType),
    extension: parseOptionalString(raw.extension),
    sizeBytes: parseNumber(raw.sizeBytes),
    checksumSha256: parseOptionalString(raw.checksumSha256),
    uploadMode: parseEnum<FileAsset['uploadMode']>(raw.uploadMode, ['DIRECT', 'PRESIGNED']),
    status: parseEnum<FileAsset['status']>(raw.status, ['PENDING', 'AVAILABLE', 'DELETED']),
    sensitivityLevel: parseEnum<FileAsset['sensitivityLevel']>(raw.sensitivityLevel, [
      'NORMAL',
      'INTERNAL',
      'RESTRICTED'
    ]),
    uploadExpiresAt: parseOptionalString(raw.uploadExpiresAt),
    createdAt: parseString(raw.createdAt),
    updatedAt: parseString(raw.updatedAt)
  };
}

function parseFileAccessUrl(value: unknown): FileAccessUrl {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid file access url');
  }
  const raw = value as RawFileAccessUrl;
  return {
    fileCode: parseString(raw.fileCode),
    action: parseEnum<FileAccessAction>(raw.action, ['PREVIEW', 'DOWNLOAD']),
    url: parseString(raw.url),
    method: parseString(raw.method),
    headers: parseStringRecord(raw.headers),
    expiresAt: parseString(raw.expiresAt),
    contentType: parseString(raw.contentType),
    filename: parseString(raw.filename)
  };
}

function parseString(value: unknown) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error('Invalid file asset');
  }
  return value;
}

function parseOptionalString(value: unknown) {
  if (value == null) {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error('Invalid file asset');
  }
  return value;
}

function parseEnum<T extends string>(value: unknown, candidates: readonly T[]) {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error('Invalid file asset');
  }
  return value as T;
}

function parseStringRecord(value: unknown) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid file access url');
  }
  const record = value as Record<string, unknown>;
  return Object.fromEntries(
    Object.entries(record).map(([key, item]) => {
      if (typeof item !== 'string') {
        throw new Error('Invalid file access url');
      }
      return [key, item];
    })
  );
}
