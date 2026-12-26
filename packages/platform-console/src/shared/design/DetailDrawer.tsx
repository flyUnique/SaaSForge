import { useOverlayFocusRestore } from '../hooks/useOverlayFocusRestore';
import { Button, Drawer } from 'antd';
import type { DrawerProps } from 'antd';
import { useEffect, useId, useRef, type ReactNode } from 'react';
import { useMediaQuery } from '../hooks/useMediaQuery';

import {
  restoreOverlayFocus,
  type OverlayFocusReturnTarget
} from '../utils/overlayFocus';

export type DrawerFocusReturnTarget = OverlayFocusReturnTarget;
type DetailDrawerProps = DrawerProps & {
  returnFocusTo?: DrawerFocusReturnTarget;
};

/** A visible exit for read/detail drawers; editor-specific close and pending rules remain caller-owned. */
export function DetailDrawer(props: DetailDrawerProps) {
  useOverlayFocusRestore(Boolean(props.open && !props.returnFocusTo));
  const mobile = useMediaQuery('(max-width: 767px)');
  const { returnFocusTo, afterOpenChange, onClose, ...drawerProps } = props;
  const focusTarget = useRef(returnFocusTo);
  focusTarget.current = returnFocusTo;
  const currentOpen = useRef(props.open);
  currentOpen.current = props.open;
  const previousOpen = useRef(props.open);
  useEffect(() => {
    const closed = previousOpen.current && !props.open;
    previousOpen.current = props.open;
    // destroyOnClose can remove rc-motion before an interrupted opening animation reports false.
    if (closed && focusTarget.current)
      queueMicrotask(() => {
        if (!currentOpen.current) restoreOverlayFocus(focusTarget.current);
      });
  }, [props.open]);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      // Conditional callers unmount before rc-drawer can run its closing animation callback.
      // StrictMode effect replay remains mounted by the time this microtask runs.
      if (focusTarget.current)
        queueMicrotask(() => {
          if (!mounted.current) restoreOverlayFocus(focusTarget.current);
        });
    };
  }, []);
  const titleId = useId();
  const namedTitle =
    props.title == null ? props.title : <DrawerTitle id={titleId} open={props.open}>{props.title}</DrawerTitle>;
  const labelledBy =
    props['aria-labelledby'] ??
    (props['aria-label'] || props.title == null ? undefined : titleId);
  const footer =
    props.footer === undefined && props.onClose ? (
      <Button disabled={props.closable === false} onClick={props.onClose}>
        关闭
      </Button>
    ) : (
      props.footer
    );
  return (
    <Drawer
      {...drawerProps}
      width={mobile ? '100%' : props.width}
      title={namedTitle}
      closable={props.closable === false ? false : { 'aria-label': '关闭', ...(typeof props.closable === 'object' ? props.closable : {}) }}
      maskClosable={props.maskClosable ?? props.closable !== false}
      aria-labelledby={labelledBy}
      keyboard={props.keyboard ?? props.closable !== false}
      footer={footer}
      onClose={onClose && (event => {
        // React portal events bubble through the component tree even when a pending child ignores Escape.
        if (event.type === 'keydown' && event.target instanceof Element && event.currentTarget instanceof Element) {
          const dialog = event.target.closest('[role="dialog"]');
          if (!event.currentTarget.contains(event.target)
            || (dialog && dialog !== event.currentTarget.querySelector('[role="dialog"]'))) return;
        }
        onClose(event);
      })}
      afterOpenChange={(open) => {
        afterOpenChange?.(open);
        if (open) return;
        // rc-drawer focuses its page trigger after this callback, even if the next
        // drawer is already open. Keep keyboard events inside the new drawer.
        const active = document.activeElement;
        const next = active instanceof HTMLElement && active.closest('.ant-drawer-open') ? active : null;
        if (!next && !focusTarget.current) return;
        queueMicrotask(() => {
          if (currentOpen.current) return;
          if (focusTarget.current) restoreOverlayFocus(focusTarget.current);
          else if (next?.closest('.ant-drawer-open') && !document.activeElement?.closest('.ant-drawer-open, [role="dialog"]')) {
            restoreOverlayFocus(() => next);
          }
        });
      }}
    />
  );
}

/** Ant owns the scrolling body. Make long read-only content reachable without adding a stop to short forms. */
function DrawerTitle({ id, open, children }: { id: string; open?: boolean; children: ReactNode }) {
  const ref = useRef<HTMLSpanElement>(null);
  useEffect(() => {
    const title = ref.current;
    const dialog = title?.closest<HTMLElement>('[role="dialog"]');
    if (!open || !title || !dialog) return;
    // A request may disable or remove its trigger. Keep Escape and Tab inside this drawer,
    // without moving focus from an editor, a new target, or an overlaid confirmation.
    const doc = dialog.ownerDocument;
    let focused: HTMLElement | undefined;
    const track = (event: FocusEvent) => {
      focused = event.target instanceof HTMLElement && dialog.contains(event.target) ? event.target : undefined;
    };
    const changes = new MutationObserver(() => {
      if (!focused || !dialog.isConnected) return;
      // A disabled button may still be active until the browser's next focus update.
      if (doc.activeElement !== doc.body && doc.activeElement !== focused) return;
      if (focused.isConnected && !focused.matches(':disabled')) return;
      focused = undefined;
      title.focus({ preventScroll: true });
    });
    doc.addEventListener('focusin', track);
    changes.observe(dialog, { childList: true, subtree: true, attributeFilter: ['disabled'] });
    return () => {
      doc.removeEventListener('focusin', track);
      changes.disconnect();
    };
  }, [open]);
  useEffect(() => {
    if (!open) return;
    const body = ref.current?.closest('.ant-drawer-content')?.querySelector<HTMLElement>(':scope > .ant-drawer-body');
    if (!body || body.hasAttribute('tabindex')) return;
    const root = body.closest('.ant-drawer');
    // Only replace rc-drawer's outer-container focus. Respect an input or nested dialog that already owns it.
    const frame = requestAnimationFrame(() => {
      if (root && body.ownerDocument.activeElement === root) ref.current?.focus({ preventScroll: true });
    });
    const clear = () => {
      if (body.getAttribute('aria-labelledby') !== id) return;
      body.removeAttribute('role');
      body.removeAttribute('aria-labelledby');
      body.removeAttribute('tabindex');
    };
    const measure = () => {
      const editable = body.querySelector('input:not([type=hidden]):enabled, textarea:enabled, [contenteditable=true]');
      if (body.scrollHeight <= body.clientHeight + 1 || editable) return clear();
      body.tabIndex = 0;
      body.setAttribute('role', 'group');
      body.setAttribute('aria-labelledby', id);
    };
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(measure) : undefined;
    const observeContent = () => {
      observer?.disconnect();
      observer?.observe(body);
      for (const child of Array.from(body.children)) observer?.observe(child);
      measure();
    };
    observeContent();
    const changes = new MutationObserver(observeContent);
    changes.observe(body, { childList: true });
    return () => { cancelAnimationFrame(frame); changes.disconnect(); observer?.disconnect(); clear(); };
  }, [id, open]);
  return typeof children === 'string'
    ? <span ref={ref} id={id} tabIndex={-1} role="heading" aria-level={2}>{children}</span>
    : <span ref={ref} id={id} tabIndex={-1}>{children}</span>;
}
