import { describe, expect, it } from 'vitest';

import { inferSmsRegion, knownTriggerPresets } from './messageCatalog';

describe('verification message presets', () => {
  it('creates OTP rules without binding a business module', () => {
    for (const preset of knownTriggerPresets) {
      expect(preset.rulePreset?.bizType).toBeUndefined();
      expect(preset.rulePreset?.bizId).toBeUndefined();
    }
  });

  it('preserves mainland and Hong Kong provider modes', () => {
    expect(knownTriggerPresets.map((preset) => inferSmsRegion(preset.configPayload))).toEqual(['MAINLAND', 'HONG_KONG']);
  });
});
