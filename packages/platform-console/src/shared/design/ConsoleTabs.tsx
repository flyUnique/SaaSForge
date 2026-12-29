import { DownOutlined } from '@ant-design/icons';
import { Tabs, type TabsProps } from 'antd';
import { useLayoutEffect, useRef, type ComponentRef } from 'react';

import { restoreOverlayFocus } from '../utils/overlayFocus';
import { getPopupContainer } from '../utils/popupContainer';
import './ConsoleTabs.css';

// rc-tabs suppresses the overflow menu for mobile user agents. Keep the same
// keyboard and touch-accessible way to reach tabs beyond the visible strip.
const renderWithOverflow: NonNullable<TabsProps['renderTabBar']> = (props, TabBar) => (
  <TabBar {...props} mobile={false} />
);

// rc-tabs resets native scrolling on focus. After the browser reveals a clipped tab,
// that reset can move the tab out from under the pointer between press and release.
function preserveScrolledTabPress(list: HTMLElement) {
  let pressed: HTMLElement | undefined;
  function onPress(event: MouseEvent) {
    pressed = undefined;
    const viewport = list.parentElement;
    if (!viewport || (!viewport.scrollLeft && !viewport.scrollTop) || event.button !== 0 || event.defaultPrevented) return;
    const target = event.target;
    if (!(target instanceof Element) || target.closest('button, a, input, select, textarea, [contenteditable="true"]')) return;
    const tab = target.closest<HTMLElement>('[role="tab"]');
    if (!tab || tab.closest('[role="tablist"]') !== list || tab.getAttribute('aria-disabled') === 'true') return;
    event.preventDefault();
    pressed = tab;
  }
  function onClick(event: MouseEvent) {
    const tab = pressed;
    pressed = undefined;
    if (tab && event.detail > 0 && event.target instanceof Node && tab.contains(event.target)) {
      tab.focus({ preventScroll: true });
    }
  }
  list.addEventListener('mousedown', onPress, true);
  list.addEventListener('click', onClick, true);
  return () => {
    list.removeEventListener('mousedown', onPress, true);
    list.removeEventListener('click', onClick, true);
  };
}

/** Keep Ant's overflow menu and extra actions outside the accessible tab list. */
type ConsoleTabsProps = TabsProps & {
  tabListLabel: string;
  /** Use when a button in a disappearing panel or dialog selects a different tab. */
  focusOnActiveChange?: boolean;
};

export function ConsoleTabs({ tabListLabel, focusOnActiveChange, ...props }: ConsoleTabsProps) {
  const previousKey = useRef(props.activeKey);
  const ref = useRef<ComponentRef<typeof Tabs>>(null);
  useLayoutEffect(() => {
    const changed = previousKey.current !== props.activeKey;
    previousKey.current = props.activeKey;
    const bar = ref.current?.nativeElement?.querySelector(':scope > .ant-tabs-nav');
    const list = bar?.querySelector<HTMLElement>(':scope > .ant-tabs-nav-wrap > .ant-tabs-nav-list');
    if (!bar || !list) return;
    const tabs = list.querySelectorAll<HTMLElement>(':scope > .ant-tabs-tab > [role="tab"]');
    if (!tabs.length) return;
    // Announce position as tab metadata without changing the name when focus returns.
    tabs.forEach((tab, index) => {
      tab.setAttribute('aria-posinset', String(index + 1));
      tab.setAttribute('aria-setsize', String(tabs.length));
    });
    const orientation = bar.getAttribute('aria-orientation') ?? list.getAttribute('aria-orientation');
    bar.removeAttribute('role');
    bar.removeAttribute('aria-orientation');
    list.setAttribute('role', 'tablist');
    list.setAttribute('aria-label', tabListLabel);
    if (orientation) list.setAttribute('aria-orientation', orientation);
    if (changed && focusOnActiveChange) {
      restoreOverlayFocus(() => list.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]'));
    }
    return preserveScrolledTabPress(list);
  });
  const moreLabel = `更多页签（${tabListLabel}）`;
  return (
    <Tabs
      {...props}
      ref={ref}
      className={['console-tabs', props.className].filter(Boolean).join(' ')}
      renderTabBar={props.renderTabBar ?? renderWithOverflow}
      popupClassName={['console-tabs-popup', props.popupClassName].filter(Boolean).join(' ')}
      locale={{ dropdownAriaLabel: moreLabel, ...props.locale }}
      more={{
        trigger: 'click',
        getPopupContainer: props.getPopupContainer ?? getPopupContainer,
        icon: <span className="console-tabs__more" aria-label={moreLabel}>更多<DownOutlined aria-hidden /></span>,
        ...props.more
      }}
    />
  );
}
