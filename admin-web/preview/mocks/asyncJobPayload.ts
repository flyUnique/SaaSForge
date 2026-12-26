import type { Fields } from './runtime';

// The task center projects schedule parameters using AsyncJobController's response rules.
// Keep the editable plan intact, including fields that must not be displayed in a job.
const references = new Set([
  'providerid',
  'providerfileid',
  'providerurl',
  'provideruri',
  'providerkey',
  'providertoken',
  'providerpath',
  'providerfileurl',
  'providerdownloadurl',
  'provideruploadurl',
  'providerdocumenturi',
  'provideraccesstoken',
  'externalproviderfileid',
  'downloadurl',
  'filedownloadurl',
  'externaldownloadtoken',
  'uploadurl',
  'fileuploadurl',
  'signurl',
  'signingurl',
  'signedurl',
  'customersignurl',
  'storagekey',
  'storageurl',
  'storageuri',
  'storagetoken',
  'storagepath',
  'archivestoragekey',
  'storageobjectpath',
  'objectkey',
  'objecturl',
  'objecturi',
  'objecttoken',
  'objectpath',
  'objectaccesstoken',
  'presignedurl',
  'presigneduri',
  'presignedtoken',
  'presignedkey',
  'presignedpath',
  'presigneddownloadpath'
]);

function sensitive(key: string) {
  if (references.has(key.replace(/[^a-zA-Z0-9]/g, '').toLowerCase())) return true;
  const tokens = new Set(
    key
      .replace(/([A-Z]+)([A-Z][a-z])/g, '$1_$2')
      .replace(/([a-z0-9])([A-Z])/g, '$1_$2')
      .toLowerCase()
      .split(/[^a-z0-9]+/)
  );
  const has = (...values: string[]) => values.some((value) => tokens.has(value));
  return (
    (has('provider', 'storage', 'object', 'presigned') && has('id', 'key', 'url', 'uri', 'path', 'token')) ||
    (has('download', 'upload') && has('url', 'uri', 'path', 'token')) ||
    (has('sign', 'signed', 'signing') && has('url', 'uri'))
  );
}

function visibleValue(value: unknown): unknown {
  if (Array.isArray(value)) return value.filter((item) => item != null).map(visibleValue);
  if (value && typeof value === 'object') return visibleJobParameters(value as Fields);
  return value;
}

export function visibleJobParameters(parameters: Fields): Fields {
  return Object.fromEntries(
    Object.entries(parameters)
      .filter(([key, value]) => value != null && !sensitive(key))
      .map(([key, value]) => [key, visibleValue(value)])
  );
}
