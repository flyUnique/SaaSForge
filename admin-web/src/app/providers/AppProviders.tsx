import { DesignProvider, DraftNavigationProvider } from '@saasforge/platform-console';
import zhCN from 'antd/locale/zh_CN';
import 'dayjs/locale/zh-cn';
import type { ReactNode } from 'react';

import { AuthProvider } from '../../features/auth/AuthProvider';
import { adminTheme } from './theme';

type AppProvidersProps = {
  children: ReactNode;
};

export function AppProviders({ children }: AppProvidersProps) {
  return (
    <DesignProvider locale={zhCN} theme={adminTheme}>
      <DraftNavigationProvider>
        <AuthProvider>{children}</AuthProvider>
      </DraftNavigationProvider>
    </DesignProvider>
  );
}
