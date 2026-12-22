import { getAuthSessionVersion } from '../../../shared/api/authSessionStorage';
import { loadSessionRecovery, removeSessionRecovery, saveSessionRecovery } from '../../../shared/api/sessionRecoveryStorage';
import { enumValue, longString, objectValue, textValue } from '../../../shared/api/strictValues';

export type ExchangeRequest = {
  direction: 'IMPORT' | 'EXPORT';
  key: string;
  templateId: string;
  templateVersionId: string;
  format: 'XLSX' | 'CSV';
  parameters: Record<string, unknown>;
};

const prefix = 'bi.exchange.request';

function parseRequest(value: unknown): ExchangeRequest {
  const raw = objectValue(value);
  const key = textValue(raw.key);
  if (!/^[a-f0-9-]{36}$/i.test(key)) throw new Error('无效的请求标识');
  return {
    direction: enumValue(raw.direction, ['IMPORT', 'EXPORT']),
    key,
    templateId: longString(raw.templateId),
    templateVersionId: longString(raw.templateVersionId),
    format: enumValue(raw.format, ['XLSX', 'CSV']),
    parameters: objectValue(raw.parameters)
  };
}

export function recoverExchangeRequest() {
  if (!getAuthSessionVersion()) return;
  try {
    return loadSessionRecovery(prefix, 'pending', parseRequest);
  } catch {
    return undefined;
  }
}

export function rememberExchangeRequest(request?: ExchangeRequest) {
  if (!getAuthSessionVersion()) return false;
  try {
    if (request) saveSessionRecovery(prefix, 'pending', request);
    else removeSessionRecovery(prefix, 'pending');
    return true;
  } catch {
    return false;
  }
}
