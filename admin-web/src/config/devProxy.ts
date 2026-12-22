type HeaderWritableRequest = {
  removeHeader: (name: string) => void;
};

export function stripBrowserCookiesFromProxyRequest(proxyRequest: HeaderWritableRequest) {
  proxyRequest.removeHeader('cookie');
}
