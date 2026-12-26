import { describe, expect, it } from 'vitest';
import { credentialEndpoint, httpProviderEndpoint, nativeOcrOrigin } from './credentialEndpoint';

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

  it('matches native OCR hosts to the vendor and region and adds the default HTTPS port', () => {
    expect(nativeOcrOrigin('https://ocr.tencentcloudapi.com/', 'TENCENT', 'ap-shanghai'))
      .toBe('https://ocr.tencentcloudapi.com:443');
    expect(nativeOcrOrigin('https://visual.volcengineapi.com', 'VOLCENGINE', 'cn-north-1'))
      .toBe('https://visual.volcengineapi.com:443');
    expect(() => nativeOcrOrigin('https://ocr.cn-north-4.myhuaweicloud.com', 'HUAWEI', 'cn-north-1')).toThrow();
    expect(() => nativeOcrOrigin('https://ocr.tencentcloudapi.com:8080', 'TENCENT', 'ap-shanghai')).toThrow();
    expect(() => nativeOcrOrigin('https://ocr-api.cn-shanghai.aliyuncs.com/read', 'ALIYUN', 'cn-shanghai')).toThrow();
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
