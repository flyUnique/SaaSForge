import { afterEach, describe, expect, it, vi } from 'vitest';

import { getManagedFunctionRoute, normalizeTimeout, publishManagedFunctionRoute } from './managedFunctionApi';

describe('managedFunctionApi', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it.each([
    ['PT1M15S', '75s'],
    ['PT1H30M', '90m'],
    ['PT2H1M3.125S', '7263.125s'],
    ['PT0.025S', '0.025s'],
    ['PT1H', '1h'],
    ['PT90S', '90s']
  ])('converts a route timeout of %s to %s without rounding', (duration, expected) => {
    expect(normalizeTimeout(duration)).toBe(expected);
  });

  it('rejects numeric duration seconds outside the current ISO duration response contract', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {
          functionCode: 'external.site-operation',
          metadataScope: 'APP',
          routeConfigVersion: 'v1',
          updatedAt: '2026-09-01 11:28:09',
          versionNo: '0',
          targets: [
            {
              code: 'direct-http',
              platform: 'ALIYUN_FC',
              transport: 'DIRECT_HTTP',
              invocationMode: 'SYNC',
              weight: 1,
              enabled: true,
              controlPlaneProfileCode: 'aliyun-sandbox',
              region: 'cn-hongkong',
              functionName: 'sandbox-runtime',
              qualifier: 'LATEST',
              endpoint: 'https://functions.example/invoke',
              sessionRouting: {
                type: 'HEADER',
                keyName: 'X-FC-Instance-Key'
              },
              timeout: 60.000000000
            }
          ]
        }
      })
    }));

    await expect(getManagedFunctionRoute('external.site-operation')).rejects.toThrow();
  });

  it('publishes provider identity, control plane profile and session affinity as one target snapshot', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {
          functionCode: 'sandbox.runtime-operation',
          metadataScope: 'GLOBAL',
          routeConfigVersion: 'v2',
          updatedAt: '2026-09-12 02:00:00',
          versionNo: '2',
          targets: [{
            code: 'aliyun-direct-http',
            platform: 'ALIYUN_FC',
            transport: 'DIRECT_HTTP',
            invocationMode: 'SYNC',
            weight: 1,
            enabled: true,
            controlPlaneProfileCode: 'aliyun-sandbox',
            region: 'cn-hongkong',
            functionName: 'sandbox-runtime',
            qualifier: 'LATEST',
            endpoint: 'https://sandbox.example/invoke',
            sessionRouting: { type: 'HEADER', keyName: 'X-FC-Instance-Key' },
            timeout: 'PT1M'
          }]
        }
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    await publishManagedFunctionRoute('sandbox.runtime-operation', {
      metadataScope: 'GLOBAL',
      routeConfigVersion: 'v2',
      expectedVersionNo: '1',
      targets: [{
        code: 'aliyun-direct-http',
        platform: 'ALIYUN_FC',
        transport: 'DIRECT_HTTP',
        invocationMode: 'SYNC',
        weight: 1,
        enabled: true,
        controlPlaneProfileCode: 'aliyun-sandbox',
        region: 'cn-hongkong',
        functionName: 'sandbox-runtime',
        qualifier: 'LATEST',
        endpoint: 'https://sandbox.example/invoke',
        sessionRouting: { type: 'HEADER', keyName: 'X-FC-Instance-Key' },
        timeout: '60.125s'
      }]
    });

    const [, init] = fetchMock.mock.calls[0];
    expect(JSON.parse(String(init.body))).toMatchObject({
      targets: [{
        platform: 'ALIYUN_FC',
        timeout: 'PT60.125S',
        controlPlaneProfileCode: 'aliyun-sandbox',
        sessionRouting: { type: 'HEADER', keyName: 'X-FC-Instance-Key' }
      }]
    });
  });

  it('parses cookie affinity without converting it into a custom header', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {
          functionCode: 'sandbox.protocol.dispatch',
          metadataScope: 'APP',
          routeConfigVersion: 'v3',
          updatedAt: '2026-09-12 03:00:00',
          versionNo: '3',
          targets: [{
            code: 'tencent-direct-http',
            platform: 'TENCENT_SCF',
            transport: 'DIRECT_HTTP',
            invocationMode: 'SYNC',
            weight: 1,
            enabled: true,
            controlPlaneProfileCode: 'tencent-sandbox',
            region: 'ap-hongkong',
            functionName: 'sandbox-runtime',
            qualifier: 'LATEST',
            endpoint: 'https://sandbox.example/invoke',
            sessionRouting: { type: 'COOKIE', keyName: 'scf-session' },
            timeout: 'PT1M'
          }]
        }
      })
    }));

    await expect(getManagedFunctionRoute('sandbox.protocol.dispatch')).resolves.toMatchObject({
      targets: [{ sessionRouting: { type: 'COOKIE', keyName: 'scf-session' } }]
    });
  });
});
