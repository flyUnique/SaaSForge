import { installAuthorizationWindow } from './mocks/credentialAuthorization';
import { createRoot } from 'react-dom/client';
import { createHashRouter, RouterProvider } from 'react-router-dom';
import { DesignProvider, DraftNavigationProvider } from '@saasforge/platform-console';
import zhCN from 'antd/locale/zh_CN';
import 'dayjs/locale/zh-cn';

import { configureAuthSessionStorage } from '../../packages/platform-console/src/shared/api/authSessionStorage';
import { FileParseArtifactAccess } from '../../packages/platform-console/src/features/file-parsing/fileParseArtifactAccess';
import { PublicRouteBase } from '../../packages/platform-console/src/shared/hooks/usePublicRoute';
import { adminTheme } from '../src/app/providers/theme';
import { adminRoutes } from '../src/app/router/router';
import '../src/shared/styles/global.css';
import { DemoScan } from './DemoScan';
import { scanRoute } from './mocks/externalLogin';
import { SessionProvider } from './SessionProvider';
import { followInNewTab, installDemo, resolveArtifactSource } from './mocks/session';

configureAuthSessionStorage({ namespace: 'saasforge.prototype', storage: 'memory' });
const linkedTenant = installDemo();
installAuthorizationWindow();
const router = createHashRouter([...adminRoutes, { path: scanRoute, element: <DemoScan /> }]);

// Plain links in the console (including portalled modals) target BrowserRouter
// paths in production. Preserve normal navigation and explicit new-tab actions.
function followConsoleLink(event: MouseEvent) {
  if (event.defaultPrevented || event.button > 1 || event.altKey || !(event.target instanceof Element)) return;
  const link = event.target.closest<HTMLAnchorElement>('a[href]');
  if (!link || link.hasAttribute('download') || link.origin !== location.origin) return;
  if (!/^\/(platform|dashboard|account|rbac)(\/|$)/.test(link.pathname)) return;
  event.preventDefault();
  const path = link.pathname + link.search + link.hash;
  if (link.target === '_blank' || event.button === 1 || event.ctrlKey || event.metaKey || event.shiftKey)
    followInNewTab(path);
  else void router.navigate(path);
}
document.addEventListener('click', followConsoleLink);
document.addEventListener('auxclick', followConsoleLink);

createRoot(document.getElementById('root')!).render(
  <DesignProvider locale={zhCN} theme={adminTheme}>
    <DraftNavigationProvider>
      <SessionProvider linkedTenant={linkedTenant}>
        <PublicRouteBase.Provider value={location.pathname + '#'}>
          <FileParseArtifactAccess.Provider value={resolveArtifactSource}>
            <RouterProvider router={router} future={{ v7_startTransition: true }} />
          </FileParseArtifactAccess.Provider>
        </PublicRouteBase.Provider>
      </SessionProvider>
    </DraftNavigationProvider>
  </DesignProvider>
);
