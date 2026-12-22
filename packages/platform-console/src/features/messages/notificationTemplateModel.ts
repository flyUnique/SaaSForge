import type { MessageChannel, TemplateBinding } from '../../shared/api/notificationApi';
import { optionalText } from './messageObjectValues';

export type MessageEventRuleTemplateBindingFormItem = {
  channel: MessageChannel;
  templateCode: string;
  required: boolean;
  routeStrategy?: {
    strategyType: string;
    required?: boolean;
    configPayload?: object;
  };
  templateRoutes?: NonNullable<TemplateBinding['templateRoutes']>;
  fallbackPolicy?: TemplateBinding['fallbackPolicy'];
};

const smsRegionRouteStrategyType = 'SMS_REGION';
const contactRegionRouteStrategyType = 'CONTACT_REGION';

type TemplateRouteStrategyDefinition = {
  label: string;
  value: string;
  supportedChannels: MessageChannel[];
  defaultFallbackPolicy: NonNullable<TemplateBinding['fallbackPolicy']>;
};

const templateRouteStrategyDefinitions: TemplateRouteStrategyDefinition[] = [
  {
    label: '短信地区识别 (SMS_REGION)',
    value: smsRegionRouteStrategyType,
    supportedChannels: ['SMS'],
    defaultFallbackPolicy: 'FAIL'
  },
  {
    label: '联系人地区识别 (CONTACT_REGION)',
    value: contactRegionRouteStrategyType,
    supportedChannels: ['EMAIL', 'SMS'],
    defaultFallbackPolicy: 'DEFAULT_TEMPLATE'
  }
];

export const templateRouteFallbackPolicyOptions: Array<{
  label: string;
  value: NonNullable<TemplateBinding['fallbackPolicy']>;
}> = [
  { label: '失败并记录', value: 'FAIL' },
  { label: '使用默认模板', value: 'DEFAULT_TEMPLATE' }
];

export function filterTemplateOption(inputValue: string, option?: { label?: unknown; value?: unknown }) {
  const keyword = inputValue.trim().toLowerCase();
  if (!keyword) {
    return true;
  }
  const label = String(option?.label ?? '').toLowerCase();
  const value = String(option?.value ?? '').toLowerCase();
  return label.includes(keyword) || value.includes(keyword);
}

export function templateRouteStrategyOptionsForChannel(channel?: MessageChannel, currentStrategyType?: string) {
  const options = templateRouteStrategyDefinitions
    .filter((definition) => !channel || definition.supportedChannels.includes(channel))
    .map((definition) => ({
      label: definition.label,
      value: definition.value
    }));
  if (currentStrategyType && !options.some((option) => option.value === currentStrategyType)) {
    const currentDefinition = templateRouteStrategyDefinitions.find(
      (definition) => definition.value === currentStrategyType
    );
    options.push({
      label: currentDefinition?.label ?? `${currentStrategyType}（当前策略）`,
      value: currentStrategyType
    });
  }
  return options;
}

export function defaultTemplateRouteStrategyType(channel?: MessageChannel) {
  if (channel === 'EMAIL') {
    return contactRegionRouteStrategyType;
  }
  if (channel === 'SMS') {
    return smsRegionRouteStrategyType;
  }
  return undefined;
}

export function defaultTemplateRouteFallbackPolicy(
  strategyType: string
): NonNullable<TemplateBinding['fallbackPolicy']> {
  return (
    templateRouteStrategyDefinitions.find((definition) => definition.value === strategyType)?.defaultFallbackPolicy ??
    'FAIL'
  );
}

export function isTemplateRouteStrategySupportedForChannel(strategyType: string, channel?: MessageChannel) {
  if (!channel) {
    return false;
  }
  return templateRouteStrategyDefinitions.some(
    (definition) => definition.value === strategyType && definition.supportedChannels.includes(channel)
  );
}

function isRegionTemplateRouteStrategy(strategyType?: string) {
  return strategyType === smsRegionRouteStrategyType || strategyType === contactRegionRouteStrategyType;
}

export function toTemplateBindingFormItem(binding: TemplateBinding): MessageEventRuleTemplateBindingFormItem {
  const routeStrategy = parseTemplateRouteStrategy(binding.routeStrategy);
  const templateRoutes = isRegionTemplateRouteStrategy(routeStrategy?.strategyType)
    ? defaultRegionTemplateRoutes(binding.templateRoutes, binding.templateCode)
    : parseTemplateRoutes(binding.templateRoutes);
  const item: MessageEventRuleTemplateBindingFormItem = {
    channel: binding.channel,
    templateCode: binding.templateCode,
    required: binding.required
  };
  if (routeStrategy) {
    item.routeStrategy = routeStrategy;
  }
  if (templateRoutes.length > 0) {
    item.templateRoutes = templateRoutes;
  }
  if (binding.fallbackPolicy) {
    item.fallbackPolicy = binding.fallbackPolicy;
  }
  return item;
}

export function defaultRegionTemplateRoutes(
  value: unknown,
  defaultMainlandTemplateCode?: string
): NonNullable<TemplateBinding['templateRoutes']> {
  const routeByKey = new Map(parseTemplateRoutes(value).map((route) => [route.routeKey, route.templateCode]));
  return [
    {
      routeKey: 'MAINLAND_CN',
      templateCode: routeByKey.get('MAINLAND_CN') ?? optionalText(defaultMainlandTemplateCode) ?? ''
    },
    {
      routeKey: 'HONG_KONG',
      templateCode: routeByKey.get('HONG_KONG') ?? ''
    }
  ];
}

export function parseTemplateBindings(value: string): MessageEventRuleTemplateBindingFormItem[] {
  try {
    const parsed = JSON.parse(value) as unknown;
    if (!Array.isArray(parsed)) {
      return [];
    }
    return parsed.flatMap((item) => {
      if (!item || typeof item !== 'object') {
        return [];
      }
      const raw = item as Record<string, unknown>;
      const channel = raw.channel;
      const templateCode = raw.templateCode;
      if (typeof channel !== 'string' || typeof templateCode !== 'string') {
        return [];
      }
      const routeStrategy = parseTemplateRouteStrategy(raw.routeStrategy);
      const templateRoutes = isRegionTemplateRouteStrategy(routeStrategy?.strategyType)
        ? defaultRegionTemplateRoutes(raw.templateRoutes, templateCode)
        : parseTemplateRoutes(raw.templateRoutes);
      const fallbackPolicy =
        raw.fallbackPolicy === 'DEFAULT_TEMPLATE' || raw.fallbackPolicy === 'FAIL' ? raw.fallbackPolicy : undefined;
      const binding: MessageEventRuleTemplateBindingFormItem = {
        channel: channel as MessageChannel,
        templateCode,
        required: Boolean(raw.required)
      };
      if (routeStrategy) {
        binding.routeStrategy = routeStrategy;
      }
      if (templateRoutes.length > 0) {
        binding.templateRoutes = templateRoutes;
      }
      if (fallbackPolicy) {
        binding.fallbackPolicy = fallbackPolicy;
      }
      return [binding];
    });
  } catch {
    return [];
  }
}

export function normalizeTemplateBinding(item: MessageEventRuleTemplateBindingFormItem): TemplateBinding {
  const routeStrategy = parseTemplateRouteStrategy(item.routeStrategy);
  const templateRoutes = parseTemplateRoutes(item.templateRoutes);
  const binding: TemplateBinding = {
    channel: item.channel,
    templateCode: item.templateCode.trim(),
    required: item.required
  };
  if (routeStrategy) {
    binding.routeStrategy = {
      strategyType: routeStrategy.strategyType,
      required: routeStrategy.required,
      configPayload: routeStrategy.configPayload as Record<string, unknown>
    };
  }
  if (templateRoutes.length > 0) {
    binding.templateRoutes = templateRoutes;
  }
  if (item.fallbackPolicy) {
    binding.fallbackPolicy = item.fallbackPolicy;
  }
  return binding;
}

function parseTemplateRouteStrategy(value: unknown): MessageEventRuleTemplateBindingFormItem['routeStrategy'] {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return undefined;
  }
  const raw = value as Record<string, unknown>;
  if (typeof raw.strategyType !== 'string' || !raw.strategyType.trim()) {
    return undefined;
  }
  return {
    strategyType: raw.strategyType,
    required: raw.required !== false,
    configPayload:
      raw.configPayload && typeof raw.configPayload === 'object' && !Array.isArray(raw.configPayload)
        ? (raw.configPayload as object)
        : {}
  };
}

function parseTemplateRoutes(value: unknown): NonNullable<TemplateBinding['templateRoutes']> {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.flatMap((item) => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) {
      return [];
    }
    const raw = item as Record<string, unknown>;
    if (typeof raw.routeKey !== 'string' || typeof raw.templateCode !== 'string') {
      return [];
    }
    const routeKey = raw.routeKey.trim();
    const templateCode = raw.templateCode.trim();
    if (!routeKey || !templateCode) {
      return [];
    }
    return [{ routeKey, templateCode }];
  });
}
