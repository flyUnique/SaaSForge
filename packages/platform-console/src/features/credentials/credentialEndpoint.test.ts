import { describe, expect, it } from 'vitest';
import { credentialEndpoint, httpProviderEndpoint } from './credentialEndpoint';

describe('credential endpoints', () => {
  it('normalizes only the authority and keeps the model path case-sensitive', () => {
    expect(httpProviderEndpoint('HTTPS://Models.Example.Com:443/Team/models', 'OPENAI_COMPATIBLE_MODELS'))
      .toBe('https://models.example.com/Team/models');
    expect(() => httpProviderEndpoint('https://models.example.com/Team/Models', 'OPENAI_COMPATIBLE_MODELS'))
      .toThrow('/models');
  });

  it.each([
    'http://demo.example.com/v1',
    'https://demo.example.com/v1/../models',
    'https://demo.example.com//models',
    'https://demo.example.com/x#fragment',
    'https://demo.example.com:0/run',
    'https://demo.example.com/x?region=demo',
    'https://user@demo.example.com/run'
  ])('rejects invalid provider endpoint %s', endpoint => {
    expect(() => httpProviderEndpoint(endpoint, 'OPENAI_COMPATIBLE')).toThrow();
  });

  it('keeps public OCR parameters separate from OAuth and rejects duplicate or unknown fields', () => {
    const value = 'https://demo.example.com/read?api-version=2026-01&language=zh';
    expect(httpProviderEndpoint(value, 'CUSTOM_OCR')).toBe(value);
    expect(() => credentialEndpoint(value, 1024)).toThrow();
    for (const field of ['language=en', 'unknown=value', 'model=', 'format=x=y']) {
      expect(() => httpProviderEndpoint(value + '&' + field, 'CUSTOM_OCR')).toThrow();
    }
  });
});
