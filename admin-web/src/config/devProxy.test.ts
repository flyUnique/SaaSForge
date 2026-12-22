import { describe, expect, it, vi } from 'vitest';

import { stripBrowserCookiesFromProxyRequest } from './devProxy';

describe('dev proxy', () => {
  it('drops browser cookies before forwarding API requests', () => {
    const proxyRequest = {
      removeHeader: vi.fn()
    };

    stripBrowserCookiesFromProxyRequest(proxyRequest);

    expect(proxyRequest.removeHeader).toHaveBeenCalledWith('cookie');
  });
});
