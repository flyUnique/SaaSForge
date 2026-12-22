import * as w from '../../shared/api/wire';
import { channelStatus } from './catalog';

const mode = w.oneOf(['WEBHOOK', 'STREAM', 'POLLING'] as const);
const field = w.record({ key: w.text, label: w.text, secret: w.boolean, required: w.boolean });
const settings: w.Parser<Record<string, string>> = value => Object.fromEntries(
  Object.entries(w.object(value)).map(([key, fieldValue]) => [key, w.string(fieldValue)])
);
export const parseImProvider = w.record({
  id: w.text, label: w.text, accountLabel: w.text,
  modes: w.list(w.record({ mode, fields: w.list(field) })), enrollmentMode: w.nullable(mode)
});
const providerChannel = w.record({
  id: w.id, publicKey: w.text, provider: w.text, mode, accountId: w.text, status: channelStatus, definitionId: w.id,
  alias: w.text, version: w.long, allowedGroups: w.list(w.text), settings, lastEventAt: w.nullable(w.webTime),
  runtime: w.oneOf(['DISABLED', 'WAITING_CALLBACK', 'LAST_CALLBACK_RECEIVED', 'RETRYING', 'RUNNING', 'WAITING_CONNECTION'] as const)
});
export function parseImProviderChannel(value: unknown) {
  const raw = w.object(value);
  return {
    ...providerChannel(raw),
    credentialIds: raw.credentialIds == null ? null : Object.fromEntries(
      Object.entries(w.object(raw.credentialIds)).map(([key, id]) => [key, w.id(id)])
    )
  };
}
export const parseImProviderEnrollment = w.record({
  id: w.id, phase: w.oneOf(['WAIT_SCAN', 'WAIT_PIN', 'WAIT_MESSAGE', 'COMPLETE', 'EXPIRED', 'CANCELLED'] as const),
  qrContent: w.nullable(w.text), instruction: w.nullable(w.text), expiresAt: w.webTime, channel: w.nullable(parseImProviderChannel),
  definitionId: w.id, alias: w.text
});

export type ImProviderMode = ReturnType<typeof mode>;
export type ImProviderField = ReturnType<typeof field>;
export type ImProvider = ReturnType<typeof parseImProvider>;
export type ImProviderChannel = ReturnType<typeof parseImProviderChannel>;
export type ImProviderEnrollment = ReturnType<typeof parseImProviderEnrollment>;
export type ImStartProviderEnrollment = Pick<ImProviderChannel, 'provider' | 'definitionId' | 'alias'>;
export type ImCreateProviderChannel = ImStartProviderEnrollment & Pick<ImProviderChannel, 'mode' | 'accountId' | 'allowedGroups'> & {
  settings: Record<string, string>; credentialIds: Record<string, string>;
};
export type ImChangeProviderChannel = Pick<ImProviderChannel, 'version' | 'settings' | 'allowedGroups'> & { credentialIds: Record<string, string> };
