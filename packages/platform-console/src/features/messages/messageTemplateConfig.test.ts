import { describe, expect, it } from 'vitest';
import { inferSmsRegion } from './messageCatalog';
import { buildTemplateChannelConfig, editableTemplateConfig, smsConfigKeys, templateConfigIssue, templateEditorConfigIssue } from './messageTemplateConfig';

describe('notification template channel changes', () => {
  it('keeps only the selected channel settings and leaves the pending editor values unchanged', () => {
    const source = {
      ...Object.fromEntries(smsConfigKeys.map(key => [key, 'old'])),
      email: { signatureMode: 'NONE' },
      actionPayload: { path: '/tasks' }
    };
    const inbox = buildTemplateChannelConfig(source, { channels: ['INBOX'], providerTemplateId: 'old' }, []);
    expect(inbox.config).toEqual({ actionPayload: source.actionPayload });
    expect(inbox.providerTemplateId).toBeUndefined();
    expect(buildTemplateChannelConfig(source, { channels: ['EMAIL'] }, []).config).toEqual({ email: source.email });
    expect(source).toHaveProperty('providerSendMode', 'old');
  });

  it('preserves a custom parameter order and defaults to the current template placeholders', () => {
    const fields = { channels: ['SMS' as const], providerTemplateId: ' ID ', signName: ' Demo ' };
    const { config, providerTemplateId } = buildTemplateChannelConfig({}, fields, ['title', 'status']);
    expect(providerTemplateId).toBe('ID');
    expect(config).toEqual({ providerParameterKeys: ['title', 'status'], providerSendMode: 'TEMPLATE_CODE', signName: 'Demo' });
    const next = buildTemplateChannelConfig({ providerParameterKeys: ['status', 'title'] }, fields, ['title', 'status']);
    expect(next.config.providerParameterKeys).toEqual(['status', 'title']);
  });

  it('distinguishes the two direct modes and drops the other region’s fields', () => {
    const fields = { channels: ['SMS' as const], providerTemplateId: 'ID', signName: 'Demo', providerSendMode: 'DIRECT_CONTENT' };
    const hk = buildTemplateChannelConfig({ providerParameterKeys: ['title'], providerRoute: 'old', signName: 'old' },
      { ...fields, smsRegion: 'HONG_KONG', providerSmsType: 'NOTIFY', globalFrom: ' MockTeam ' }, []);
    expect(hk.providerTemplateId).toBeUndefined();
    expect(hk.config).toEqual({ providerSendMode: 'DIRECT_CONTENT', providerSmsType: 'NOTIFY', globalFrom: 'MockTeam' });
    expect(inferSmsRegion(hk.config)).toBe('HONG_KONG');
    const mainland = buildTemplateChannelConfig(hk.config, { ...fields, smsRegion: 'MAINLAND' }, []);
    expect(mainland.providerTemplateId).toBeUndefined();
    expect(mainland.config).toEqual({ providerSendMode: 'DIRECT_CONTENT', signName: 'Demo' });
    expect(inferSmsRegion(mainland.config)).toBe('MAINLAND');
  });
});

describe('notification template config fields', () => {
  it('keeps the advanced editor independent of the controls for SMS and email', () => {
    const config = {
      providerSendMode: 'TEMPLATE_CODE', signName: 'Demo', globalFrom: 'DemoTeam', providerSmsType: 'NOTIFY',
      providerSignName: 'Demo', email: { signature: { mode: 'NONE' } },
      providerParameterKeys: ['status', 'title'], providerRoute: 'SMS', actionPayload: { path: '/tasks' }
    };
    const advanced = editableTemplateConfig(config);
    expect(advanced).toEqual({ providerParameterKeys: ['status', 'title'], providerRoute: 'SMS', actionPayload: { path: '/tasks' } });
    expect(templateEditorConfigIssue(advanced)).toBeUndefined();
    for (const key of ['signName', 'providerSignName', 'providerSendMode', 'providerSmsType', 'globalFrom', 'email']) {
      expect(templateEditorConfigIssue({ [key]: 'new' })).toMatchObject({ path: [key], field: 'key' });
    }
    expect(config.email.signature.mode).toBe('NONE');
    expect(config.signName).toBe('Demo');
  });

  it('validates explicit provider parameter order only for the template code mode', () => {
    const issue = (providerParameterKeys: unknown) => templateEditorConfigIssue({ providerParameterKeys }, ['key']);
    expect(issue(['a', 'b'])).toBeUndefined();
    expect(issue('key')?.field).toBe('key');
    expect(issue([1])?.field).toBe('key');
    expect(issue([])?.field).toBe('key');
    expect(issue(['a', '  '])?.path).toEqual(['providerParameterKeys', 1]);
    expect(issue(['a', 'b', 'a'])?.path).toEqual(['providerParameterKeys', 2]);
    expect(templateEditorConfigIssue({ providerParameterKeys: [] }, [])).toBeUndefined();
    expect(templateEditorConfigIssue({ providerParameterKeys: ['a', 'a'] })).toBeUndefined();
    expect(templateEditorConfigIssue({}, ['key'])).toBeUndefined();
  });

  it('limits the root object to provider settings, email and inbox actions', () => {
    expect(templateConfigIssue({ tag: 'x' })?.path).toEqual(['tag']);
    expect(templateConfigIssue({ email: { contentType: 'legacy' } })?.path).toEqual(['email', 'contentType']);
    expect(templateConfigIssue({ email: {}, actionPayload: null, providerRoute: 'SMS' })).toBeUndefined();
  });

  it('accepts only the supported action properties and local paths', () => {
    const issue = (actionPayload: unknown) => templateConfigIssue({ actionPayload });
    expect(issue('path')?.path).toEqual(['actionPayload']);
    expect(issue([])?.path).toEqual(['actionPayload']);
    expect(issue({ url: '/tasks' })?.path).toEqual(['actionPayload', 'url']);
    for (const path of ['', 'tasks', '//other', '/a\nb', '/\u0085', '/' + 'a'.repeat(2048)]) {
      expect(issue({ path })?.path).toEqual(['actionPayload', 'path']);
    }
    for (const target of [42, [], {}, 'x'.repeat(257)]) {
      expect(issue({ target })?.path).toEqual(['actionPayload', 'target']);
    }
    expect(issue({ target: 'x'.repeat(256), path: '/' + 'a'.repeat(2047), idParam: 'id', idField: null })).toBeUndefined();
  });
});
