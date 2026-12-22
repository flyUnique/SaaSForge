import { describe, expect, it } from 'vitest';

import type { TriggerDefinition } from '../../shared/api/notificationApi';
import {
  defaultTriggerFieldRecipientConfig,
  normalizeTriggerFieldRecipientConfig,
  triggerConditionFieldNames,
  triggerEventPayloadVariables,
  triggerFields
} from './triggerDefinitionFields';

function definition(): TriggerDefinition {
  return {
    kind: 'EVENT', code: 'foundation.changed', displayName: 'Changed', sourceModule: 'test', schemaVersion: 1,
    fields: [{ fieldName: 'declaredId', fieldType: 'STRING', required: true,
      templateAllowed: true, conditionAllowed: true }],
    templateVariables: [], eventPayloadVariables: [], conditionFields: [],
    recommendedStrategyTypes: [], sampleVariables: {}, availableContextEnrichers: [], resolvedTemplateVariables: []
  };
}

describe('current trigger contracts', () => {
  it('keeps declared fields available without promoting them into conditions or template variables', () => {
    const trigger = definition();
    expect(triggerFields(trigger)).toEqual(trigger.fields);
    expect(triggerConditionFieldNames(trigger)).toEqual([]);
    expect(triggerEventPayloadVariables(trigger)).toEqual([]);
  });

  it('reads the dedicated arrays independently of field capability flags', () => {
    const trigger = definition();
    trigger.conditionFields = [{ ...trigger.fields[0], fieldName: 'conditionOnly' }];
    trigger.eventPayloadVariables = [{ fieldName: 'payloadOnly', fieldType: 'STRING', required: false }];
    expect(triggerConditionFieldNames(trigger)).toEqual(['conditionOnly']);
    expect(triggerEventPayloadVariables(trigger).map((value) => value.fieldName)).toEqual(['payloadOnly']);
  });

  it('requires a field choice instead of binding a business candidate automatically', () => {
    expect(defaultTriggerFieldRecipientConfig()).toEqual({
      recipientType: 'SYS_USER', recipientIdField: '', directAddressAllowed: false
    });
    expect(normalizeTriggerFieldRecipientConfig({ recipientType: 'EMAIL_ADDRESS' }).recipientIdField).toBe('');
  });

  it('preserves an explicit recipient type and field binding', () => {
    expect(normalizeTriggerFieldRecipientConfig({ recipientType: 'PHONE_NUMBER', recipientIdField: ' declaredId ',
      directAddressAllowed: true })).toEqual({ recipientType: 'PHONE_NUMBER', recipientIdField: 'declaredId',
      directAddressAllowed: true });
  });

  it('rejects an unknown stored recipient type', () => {
    expect(() => normalizeTriggerFieldRecipientConfig({ recipientType: 'CHANNEL' })).toThrow();
  });
});
