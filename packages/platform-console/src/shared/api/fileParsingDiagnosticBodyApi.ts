import { requestBlob, type BlobResponse } from './httpClient';
import { getAuthSessionVersion, subscribeAuthSession } from './authSessionStorage';

/** Read through the authenticated artifact endpoint; storage CORS is not a browser prerequisite. */
export async function getFileParseDiagnosticArtifactBody(requestId: string, artifactId: string, signal?: AbortSignal): Promise<BlobResponse> {
  if (![requestId, artifactId].every(id => /^[1-9]\d*$/.test(id))) throw new Error('Invalid artifact identity');
  const session = getAuthSessionVersion();
  const controller = new AbortController();
  const abort = () => controller.abort();
  signal?.addEventListener('abort', abort, { once: true });
  if (signal?.aborted) controller.abort();
  const unsubscribe = subscribeAuthSession(() => { if (session !== getAuthSessionVersion()) controller.abort(); });
  try {
    return await requestBlob(`/file-parsing/requests/${requestId}/artifacts/${artifactId}/content`, {
      method: 'GET', cache: 'no-store', redirect: 'error', signal: controller.signal
    });
  } finally { unsubscribe(); signal?.removeEventListener('abort', abort); }
}
