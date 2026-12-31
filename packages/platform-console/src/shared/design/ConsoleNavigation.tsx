import { useRecoveryFocus } from '../hooks/useRecoveryFocus';
import { MenuFoldOutlined, MenuOutlined, MenuUnfoldOutlined, SearchOutlined } from '@ant-design/icons';
import { Button, Drawer, Empty, Input, Layout, Menu } from 'antd';
import type { MenuProps } from 'antd';
import { useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { useLocation } from 'react-router-dom';
import './foundation.css';
import { useNavigationSearchKeys } from './useNavigationSearchKeys';
import { useMediaQuery } from '../hooks/useMediaQuery';
import { mobileNavigationQuery, useNavigationFocusReturn } from '../hooks/useNavigationFocusReturn';

export function useConsoleNavigation(title: string) {
  const { pathname } = useLocation();
  const contentRef = useRef<HTMLElement>(null);
  const toggleRef = useRef<HTMLButtonElement>(null);
  const onContentClickCapture = useRecoveryFocus();
  const previousPath = useRef(pathname);
  const mobile = useMediaQuery(mobileNavigationQuery);
  const compact = useMediaQuery('(max-width: 1023px)');
  const [drawer, setDrawer] = useState<'inactive' | 'open' | 'dismissed'>('inactive');
  const [collapsed, setCollapsed] = useState(compact);
  useLayoutEffect(() => {
    if (mobile || drawer === 'inactive') return;
    // Expanding to a sidebar unmounts the whole drawer, including its close button.
    if (drawer === 'open' && document.activeElement === document.body) toggleRef.current?.focus({ preventScroll: true });
    setDrawer('inactive');
  }, [mobile, drawer]);
  useEffect(() => { setCollapsed(compact); }, [compact]);
  useEffect(() => { document.title = `${title} · SaaSForge`; }, [title]);
  useEffect(() => {
    if (previousPath.current !== pathname) {
      previousPath.current = pathname;
      setDrawer('inactive');
      // A checked page switcher stays mounted. Moving focus to main would consume the next arrow key.
      const main = contentRef.current;
      if (!main?.querySelector('nav [role="radiogroup"] input:checked:focus')) main?.focus();
    }
  }, [pathname]);
  const closeOnSelect = () => {
    // Only an ordinary dismissal should animate and restore the toggle. On selection
    // remove the mask immediately so the new page can receive the very first click.
    if (mobile) {
      setDrawer('inactive');
      contentRef.current?.focus();
    }
  };
  const dismissDrawer = () => {
    setDrawer('dismissed');
    // A quick Escape can interrupt the enter animation before rc-drawer restores focus.
    toggleRef.current?.focus({ preventScroll: true });
  };
  return { contentRef, onContentClickCapture, toggleRef, drawer, setDrawer, dismissDrawer, mobile, collapsed, setCollapsed, closeOnSelect };
}

type Navigation = ReturnType<typeof useConsoleNavigation>;

export function NavigationSidebar({ navigation, children }: { navigation: Navigation; children: ReactNode }) {
  const { pathname } = useLocation();
  const focus = useNavigationFocusReturn(navigation.toggleRef,
    navigation.mobile ? 'mobile' : navigation.collapsed ? 'collapsed' : 'expanded', pathname);
  if (navigation.mobile && navigation.drawer === 'inactive') return null;
  return navigation.mobile ? (
    <Drawer aria-label="导航" title="导航" open={navigation.drawer === 'open'} onClose={navigation.dismissDrawer}
      placement="left" width={280} className="console-navigation-drawer" styles={{ body: { padding: 0 } }}>
      <nav aria-label="主导航" className="console-navigation-drawer__body">{children}</nav>
    </Drawer>
  ) : <Layout.Sider width={216} collapsedWidth={64} collapsed={navigation.collapsed} theme="light" className="admin-layout__sider">
    <nav aria-label="主导航" {...focus}>{children}</nav>
  </Layout.Sider>;
}

type MenuItems = NonNullable<MenuProps['items']>;

export type NavigationShortcut = { path: string; label: string };

function searchText(label: string) {
  return label.replace(/\s+/g, '').toLocaleLowerCase();
}

function matchingMenuItems(items: MenuItems, query: string, matched: Set<string>): MenuItems {
  return items.flatMap((item): MenuItems => {
    if (!item || !('label' in item)) return [];
    if ('disabled' in item && item.disabled) return [];
    if ('children' in item && item.children) {
      const children = matchingMenuItems(item.children, query, matched);
      return children.length ? [{ type: 'group', key: item.key, label: item.label, children }] : [];
    }
    if (typeof item.label !== 'string' || !searchText(item.label).includes(query)) return [];
    if (typeof item.key !== 'string' || matched.has(item.key)) return [];
    matched.add(item.key);
    return [item];
  });
}

const MENU_PRELOAD_DELAY_MS = 80;

function withMenuPreloading(
  items: MenuItems, schedule: (path: string) => void, cancel: () => void, preload: (path: string) => void
): MenuItems {
  return items.map(item => {
    if (!item || item.type === 'divider') return item;
    if ('children' in item) {
      return { ...item, children: withMenuPreloading(item.children ?? [], schedule, cancel, preload) };
    }
    const path = item.key;
    if (item.type === 'group' || item.disabled || typeof path !== 'string' || !path.startsWith('/')) return item;
    return {
      ...item,
      onMouseEnter: info => { item.onMouseEnter?.(info); schedule(path); },
      onMouseLeave: info => { item.onMouseLeave?.(info); cancel(); },
      onFocus: () => { cancel(); preload(path); }
    };
  });
}

export function NavigationMenu({ navigation, items, shortcuts, onClick, onPreload, ...menuProps }: MenuProps & {
  navigation: Navigation;
  items: MenuItems;
  shortcuts?: NavigationShortcut[];
  onPreload?: (path: string) => void;
}) {
  const [search, setSearch] = useState('');
  const collapsed = !navigation.mobile && navigation.collapsed;
  const query = collapsed ? '' : searchText(search);
  const resultsId = useId();
  const statusId = useId();
  const keys = useNavigationSearchKeys({
    mobile: navigation.mobile, collapsed, expand: navigation.setCollapsed, search, clear: () => setSearch('')
  });
  const hoverTimer = useRef<ReturnType<typeof setTimeout>>();
  const cancelPreload = useCallback(() => clearTimeout(hoverTimer.current), []);
  useEffect(() => cancelPreload, [cancelPreload, items, onPreload, query, shortcuts]);
  const { visibleItems, count } = useMemo(() => {
    const matched = new Set<string>();
    const matches = query ? matchingMenuItems(items, query, matched) : items;
    if (query && shortcuts) {
      const extra = shortcuts.flatMap(({ path, label }) => {
        const [parent, task] = label.split(' · ');
        if (matched.has(path) || !searchText(label).includes(query)) return [];
        // An exact menu name should open that page, even if its tabs have additional search labels.
        if (task && matched.has(path.split('?')[0]) && searchText(parent) === query) return [];
        matched.add(path);
        return [{ key: path, label, title: label }];
      });
      if (extra.length) matches.push({ type: 'group', key: 'task-search', label: '相关功能', children: extra });
    }
    const count = matched.size;
    if (!onPreload) return { visibleItems: matches, count };
    const visibleItems = withMenuPreloading(matches, path => {
      cancelPreload();
      hoverTimer.current = setTimeout(() => onPreload(path.split('?')[0]), MENU_PRELOAD_DELAY_MS);
    }, cancelPreload, path => onPreload(path.split('?')[0]));
    return { visibleItems, count };
  }, [cancelPreload, items, onPreload, query, shortcuts]);
  // rc-menu keeps the popup mounted for a frame after closing the group.
  // That frame must not intercept a click intended for the newly opened page.
  const { openKeys } = menuProps;
  const menuItems = useMemo<MenuItems>(() => {
    if (!collapsed || !openKeys) return visibleItems;
    return visibleItems.map(item => {
      if (!item || !('children' in item) || item.type === 'group' || openKeys.includes(String(item.key))) return item;
      return { ...item, popupStyle: { ...item.popupStyle, visibility: 'hidden' } };
    });
  }, [collapsed, openKeys, visibleItems]);

  return <>
    {!collapsed && <div className="console-navigation-search">
      <Input ref={keys.input} aria-label="搜索导航" placeholder="搜索页面" prefix={<SearchOutlined aria-hidden />} allowClear
        aria-keyshortcuts={navigation.mobile ? undefined : 'Control+k Meta+k'}
        aria-controls={resultsId} aria-describedby={query ? statusId : undefined}
        suffix={!navigation.mobile && !search ? <kbd aria-hidden>{/Mac/.test(navigator.platform) ? '⌘ K' : 'Ctrl K'}</kbd> : <span />}
        value={search} onChange={event => setSearch(event.target.value)} onKeyDown={keys.onSearchKey} />
      {query && count > 0 && <div role="status" id={statusId} className="console-navigation-search__status">
        {count === 1 ? '1 个结果 · 回车打开' : `${count} 个结果 · ↑ ↓ 选择`}
      </div>}
    </div>}
    <div className="admin-layout__menu-scroll" id={resultsId} ref={keys.results} onKeyDownCapture={keys.onResultKey}>
      <Menu {...menuProps} inlineCollapsed={collapsed} items={menuItems}
        onClick={info => {
          cancelPreload();
          onPreload?.(info.key.split('?')[0]);
          keys.resetOrigin();
          setSearch('');
          if (query && !navigation.mobile) navigation.contentRef.current?.focus();
          onClick?.(info);
        }} />
      {query && !visibleItems.length && <div role="status" id={statusId}>
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="未找到匹配的页面" />
      </div>}
    </div>
  </>;
}

export function NavigationToggle({ navigation }: { navigation: Navigation }) {
  if (!navigation.mobile) return <Button ref={navigation.toggleRef} type="text" className="console-navigation-toggle"
    aria-label={navigation.collapsed ? '展开导航' : '收起导航'} aria-expanded={!navigation.collapsed}
    icon={navigation.collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
    onClick={() => navigation.setCollapsed(value => !value)} />;
  return <Button ref={navigation.toggleRef} type="text" className="console-navigation-toggle" aria-label="打开导航" aria-expanded={navigation.drawer === 'open'}
    icon={<MenuOutlined />} onClick={() => navigation.setDrawer('open')} />;
}

export function SkipToContent({ navigation }: { navigation: Navigation }) {
  return <a className="console-skip-link" href="#console-main" onClick={event => {
    event.preventDefault();
    navigation.contentRef.current?.focus();
  }}>跳到主内容</a>;
}
