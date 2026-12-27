import type { MessageChannel } from '../../shared/api/notificationApi';
import type { SmsRegion } from './messageCatalog';
import { optionalText } from './messageObjectValues';

type Fields = {
  channels: MessageChannel[];
  providerTemplateId?: string;
  providerSendMode?: string;
  providerSmsType?: string;
  smsRegion?: SmsRegion;
  signName?: string;
  globalFrom?: string;
};

const internationalKeys = ['providerSmsType', 'globalFrom', 'globalRegion', 'globalEndpointOverride',
  'globalChannelId', 'globalValidityPeriod', 'globalTaskId'];

// Keep the channel-specific fields in sync with MessageTemplateConfigNormalizer.validateChannels.
export const smsConfigKeys = ['providerSendMode', 'providerParameterKeys', 'providerRoute', 'signName', ...internationalKeys];

export function buildTemplateChannelConfig(
  source: Record<string, unknown>,
  values: Fields,
  parameterKeys: string[]
) {
  const config = { ...source };
  let providerTemplateId: string | undefined;
  delete config.providerSignName;
  if (!values.channels.includes('INBOX')) delete config.actionPayload;
  if (!values.channels.includes('EMAIL')) delete config.email;

  if (!values.channels.includes('SMS')) {
    for (const key of smsConfigKeys) delete config[key];
  } else if (values.smsRegion === 'HONG_KONG') {
    config.providerSendMode = 'DIRECT_CONTENT';
    config.providerSmsType = optionalText(values.providerSmsType) ?? 'OTP';
    config.globalFrom = optionalText(values.globalFrom);
    delete config.providerParameterKeys;
    delete config.signName;
    delete config.providerRoute;
  } else {
    for (const key of internationalKeys) delete config[key];
    config.signName = optionalText(values.signName);
    config.providerSendMode = values.providerSendMode || 'TEMPLATE_CODE';
    if (config.providerSendMode === 'TEMPLATE_CODE') {
      providerTemplateId = optionalText(values.providerTemplateId);
      if (!Array.isArray(config.providerParameterKeys)) config.providerParameterKeys = parameterKeys;
    } else {
      delete config.providerParameterKeys;
    }
  }
  return { config, providerTemplateId };
}
