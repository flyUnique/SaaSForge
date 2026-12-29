import { theme } from 'antd';
import type { CSSProperties } from 'react';

/** Sample drawers render outside the workbench and need the same local theme. */
export function useGoldenTheme() {
  const { token } = theme.useToken();
  return {
    '--golden-border': token.colorBorderSecondary,
    '--golden-panel': token.colorBgContainer,
    '--golden-surface': token.colorFillAlter,
    '--golden-muted': token.colorTextSecondary,
    '--golden-accent': token.colorPrimary
  } as CSSProperties;
}
