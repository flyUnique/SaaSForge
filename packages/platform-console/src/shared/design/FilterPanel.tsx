import { Button, Collapse, Form, Tag } from 'antd';
import { useRef, useState, type ReactNode } from 'react';
import { useMediaQuery } from '../hooks/useMediaQuery';
import './FilterPanel.css';

type FilterPanelProps = {
  children: ReactNode;
  label?: ReactNode;
  /** Explicit display fields from the submitted query. Use true to omit a sensitive value. */
  applied?: Record<string, string | true | undefined | null>;
  onClear?: () => void;
  clearLabel?: string;
  disabled?: boolean;
};

/** The submitted query and the form draft are independent. Collapse never destroys the form. */
export function FilterPanel({ children, label = '筛选条件', applied, onClear, clearLabel = '清空条件', disabled }: FilterPanelProps) {
  const mobile = useMediaQuery('(max-width: 767px)');
  const [state, setState] = useState<'closed' | 'expanded' | 'submitted'>('closed');
  const root = useRef<HTMLDivElement>(null);
  const conditions = Object.entries(applied ?? {}).filter(([, value]) => Boolean(value));

  function focusFilters() {
    const target = root.current?.querySelector<HTMLElement>(mobile
      ? '.ant-collapse-header' : 'input:not(:disabled):not([type="hidden"]), button:not(:disabled)');
    target?.focus({ preventScroll: true });
  }

  function collapse() {
    if (!mobile || state !== 'expanded') return;
    setState('submitted');
    focusFilters();
  }

  const panel = <Collapse ghost className={`console-filter-panel${mobile ? '' : ' console-filter-panel--desktop'}`}
    activeKey={!mobile || state === 'expanded' ? ['filters'] : []}
    onChange={keys => setState(keys.includes('filters') ? 'expanded' : 'closed')}
    items={[{ key: 'filters', label, forceRender: true, children,
      styles: {
        header: { padding: '10px 12px' },
        // Keep result actions stationary on submit. Manual toggles still animate.
        body: { padding: mobile ? '0 12px 12px' : 0, display: mobile && state === 'submitted' ? 'none' : undefined }
      }
    }]} />;

  if (!applied) return panel;
  return <div className="console-filter-set" ref={root}>
    <Form.Provider onFormFinish={collapse}>{panel}</Form.Provider>
    {conditions.length > 0 && <div className="console-applied-filters" role="group" aria-label="生效中的筛选条件">
      <span>已筛选</span>
      {conditions.map(([name, value]) => <Tag key={name}>
        {value === true ? name : `${name} ${value}`}
      </Tag>)}
      {onClear && <Button type="link" size="small" disabled={disabled}
        onClick={() => { onClear(); focusFilters(); }}>{clearLabel}</Button>}
    </div>}
  </div>;
}
