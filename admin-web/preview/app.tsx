import { installAuthorizationWindow } from './mocks/credentialAuthorization';
import { createRoot } from 'react-dom/client';
import { createHashRouter, RouterProvider } from 'react-router-dom';
import { DesignProvider, DraftNavigationProvider } from '@saasforge/platform-console';
import zhCN from 'antd/locale/zh_CN';
import 'dayjs/locale/zh-cn';

import { configureAuthSessionStorage } from '../../packages/platform-console/src/shared/api/authSessionStorage';
import { ContractDebugSigningInstructions } from '../../packages/platform-console/src/features/contract/template/debugSigningInstructions';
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
const signingInstructions = {
  title: '本次调试只创建模拟合同实例',
  description:
    '沿用已发布版本的样例数据和默认我方签署配置，在本地模拟合同生成、签署和归档。不会调用 eSign 或联系签署方。',
  accountTitle: '请使用虚构的业务相对方信息',
  accountDescription:
    '请填写虚构姓名和机构名称，邮箱可使用 demo@example.invalid。请勿填写真实个人资料。样例数据只用于填充合同正文。',
  namePlaceholder: '请输入虚构的签署人姓名',
  organizationPlaceholder: '请输入虚构的机构名称',
  accountError: '请填写用于调试的虚构手机号或邮箱，例如 demo@example.invalid。',
  created: '模拟合同已创建，正在生成本地签署链接'
};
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
            <ContractDebugSigningInstructions.Provider value={signingInstructions}>
              <RouterProvider router={router} future={{ v7_startTransition: true }} />
            </ContractDebugSigningInstructions.Provider>
          </FileParseArtifactAccess.Provider>
        </PublicRouteBase.Provider>
      </SessionProvider>
    </DraftNavigationProvider>
  </DesignProvider>
);
