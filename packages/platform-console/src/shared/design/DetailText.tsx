import { Button } from 'antd';
import { useId, useLayoutEffect, useRef, useState } from 'react';
import { restoreOverlayFocus } from '../utils/overlayFocus';
import './DetailText.css';

type Props = { label: string; text: string };

/** Preserve the original whitespace and let long output be read inline or scrolled with the keyboard. */
export function DetailText({ label, text }: Props) {
  const viewport = useRef<HTMLPreElement>(null);
  const id = useId();
  const action = useRef<HTMLButtonElement>(null);
  const [mode, setMode] = useState<'plain' | 'reading' | 'collapsed' | 'expanded'>('plain');
  const expanded = mode === 'expanded';
  const overflow = expanded || mode === 'collapsed';

  useLayoutEffect(() => {
    const element = viewport.current;
    if (!element) return;
    const measure = (reset = false) => {
      if (!element.clientHeight) return;
      // Measure against the actual CSS cap, including changes in viewport height.
      const open = element.classList.contains('is-expanded');
      if (open) element.classList.remove('is-expanded');
      const clipped = element.scrollHeight > element.clientHeight + 1;
      if (open) element.classList.add('is-expanded');
      if (clipped) {
        setMode(open && !reset ? 'expanded' : 'collapsed');
      } else {
        const active = element.ownerDocument.activeElement;
        setMode(active === element || active === action.current ? 'reading' : 'plain');
      }
    };
    measure(true);
    const resize = () => measure();
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(resize) : undefined;
    observer?.observe(element);
    window.addEventListener('resize', resize);
    return () => {
      observer?.disconnect();
      window.removeEventListener('resize', resize);
    };
  }, [label, text]);

  useLayoutEffect(() => {
    if (mode === 'reading') restoreOverlayFocus(() => viewport.current);
  }, [mode]);

  return <div className="console-detail-text">
    {overflow && <Button ref={action} type="link" size="small" aria-controls={id} aria-expanded={expanded}
      onClick={() => setMode(expanded ? 'collapsed' : 'expanded')}>{expanded ? '收起' : '展开全部'}{label}</Button>}
    <pre ref={viewport} id={id} className={expanded ? 'is-expanded' : undefined}
      role="group" aria-label={label} tabIndex={mode === 'collapsed' ? 0 : mode === 'reading' ? -1 : undefined}
      onBlur={() => { if (mode === 'reading') setMode('plain'); }}>{text}</pre>
  </div>;
}
