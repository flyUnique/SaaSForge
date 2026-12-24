import { createContext, useContext } from 'react';

// A host mounted under a subpath or a hash router can supply its route prefix.
export const PublicRouteBase = createContext('');

export function usePublicRoute(path: string) {
  const prefix = useContext(PublicRouteBase);
  const url = new URL(prefix + path, window.location.origin);
  if (url.origin !== window.location.origin) throw new Error('分享路径必须位于当前站点');
  return url.href;
}
