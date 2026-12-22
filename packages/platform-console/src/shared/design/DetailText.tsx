import { Button } from 'antd';
import { useId, useLayoutEffect, useRef, useState } from 'react';
import './DetailText.css';

type Props = { label: string; text: string };

/** Preserve the original whitespace and let long output be read inline or scrolled with the keyboard. */
export function DetailText({ label, text }: Props) {
  const viewport = useRef<HTMLPreElement>(null);
  const id = useId();
  const [expanded, setExpanded] = useState(false);
  const [overflow, setOverflow] = useState(false);
  useLayoutEffect(() => {
    const element = viewport.current;
    if (!element) return;
    const measure = () => {
      if (!expanded) setOverflow(element.scrollHeight > element.clientHeight + 1);
    };
    measure();
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(measure) : undefined;
    observer?.observe(element);
    return () => observer?.disconnect();
  }, [text, expanded]);

  return <div className="console-detail-text">
    {overflow && <Button type="link" size="small" aria-controls={id} aria-expanded={expanded}
      onClick={() => setExpanded(!expanded)}>{expanded ? '收起' : '展开全部'}{label}</Button>}
    <pre ref={viewport} id={id} className={expanded ? 'is-expanded' : undefined}
      role="group" aria-label={label} tabIndex={overflow && !expanded ? 0 : undefined}>{text}</pre>
  </div>;
}
