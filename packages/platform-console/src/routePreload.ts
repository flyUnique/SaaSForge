import { matchRoutes } from 'react-router-dom';
import type { RouteObject } from 'react-router-dom';

/** Call for a destination from the current user's visible navigation. */
export function preloadRoutePage(routes: RouteObject[], path: string) {
  const matches = matchRoutes(routes, path);
  const handle = matches?.[matches.length - 1]?.route.handle as { preload?: () => void } | undefined;
  handle?.preload?.();
}
