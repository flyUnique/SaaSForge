import { RightOutlined } from '@ant-design/icons';
import { App, ConfigProvider } from 'antd';
import type { ConfigProviderProps, ThemeConfig } from 'antd';
import { useMemo } from 'react';
import type { ReactNode } from 'react';
import { platformTheme } from './theme';
import { useMediaQuery } from '../hooks/useMediaQuery';
import { useOverlayValidationVisibility } from '../hooks/useOverlayValidationVisibility';
import './foundation.css';

export function DesignProvider({ children, theme = platformTheme, locale }: {
  children: ReactNode;
  theme?: ThemeConfig;
  locale?: ConfigProviderProps['locale'];
}) {
  const reducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)');
  useOverlayValidationVisibility();
  const effectiveTheme = useMemo(() => reducedMotion
    ? { ...theme, token: { ...theme.token, motion: false } }
    : theme, [reducedMotion, theme]);
  const effectiveLocale = useMemo(() => locale?.Pagination?.page_size === '页码'
    ? { ...locale, Pagination: { ...locale.Pagination, page_size: '每页条数' } }
    : locale, [locale]);
  return <ConfigProvider theme={effectiveTheme} locale={effectiveLocale}
    button={{ autoInsertSpace: false }}
    collapse={{ expandIcon: ({ isActive }) => <RightOutlined aria-hidden="true" rotate={isActive ? 90 : undefined} /> }}
    form={{ scrollToFirstError: { focus: true } }}
    modal={{ closable: { 'aria-label': '关闭' } }}
    drawer={{ closable: { 'aria-label': '关闭' } }}><App>{children}</App></ConfigProvider>;
}
