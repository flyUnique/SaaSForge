import { Button, Collapse, ConfigProvider, Form, Tag, theme } from 'antd';
import { useRef, useState, type ReactNode } from 'react';
import { useMediaQuery } from '../hooks/useMediaQuery';
import { restoreOverlayFocus } from '../utils/overlayFocus';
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
  const [expanded, setExpanded] = useState(false);
  const { token } = theme.useToken();
  const root = useRef<HTMLDivElement>(null);
  const conditions = Object.entries(applied ?? {}).filter(([, value]) => Boolean(value));

  function focusFilters() {
    const target = root.current?.querySelector<HTMLElement>(mobile
      ? '.ant-collapse-header' : 'input:not(:disabled):not([type="hidden"]), button:not(:disabled)');
    // A tall filter can leave its collapsed heading above the viewport.
    restoreOverlayFocus(() => target);
  }

  function collapse() {
    if (!mobile || !expanded) return;
    setExpanded(false);
    focusFilters();
  }

  // A moving viewport can expose the result buttons beneath an opening filter.
  // Skip only the height animation, preserving the form controls' own motion preference.
  const panel = <ConfigProvider theme={{ token: { motion: false } }}>
    <Collapse ghost className={`console-filter-panel${mobile ? '' : ' console-filter-panel--desktop'}`}
      activeKey={!mobile || expanded ? ['filters'] : []}
      onChange={keys => setExpanded(keys.includes('filters'))}
      items={[{
        key: 'filters', label, forceRender: true,
        onKeyDown: event => {
          if (event.key !== ' ' || event.target !== event.currentTarget.querySelector('.ant-collapse-header')) return;
          event.preventDefault();
          if (!event.repeat) setExpanded(value => !value);
        },
        children: <ConfigProvider theme={{ token: { motion: token.motion } }}>{children}</ConfigProvider>,
        styles: {
          header: { padding: '10px 12px' },
          body: { padding: mobile ? '0 12px 12px' : 0 }
        }
      }]} />
  </ConfigProvider>;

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
