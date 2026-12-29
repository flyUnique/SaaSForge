import { CheckOutlined, CopyOutlined } from '@ant-design/icons';
import { Button, Input, Tooltip, Typography } from 'antd';
import { useEffect, useState, type ComponentProps, type ReactNode } from 'react';

type CopyProps = {
  value: string;
  label: string;
  copyLabel?: string;
};

type TextProps = CopyProps & Pick<ComponentProps<typeof Typography.Text>, 'className' | 'code' | 'style' | 'type'> & {
  children?: ReactNode;
};

export function CopyableText({ value, label, copyLabel, children, ...textProps }: TextProps) {
  return <>
    <Typography.Text {...textProps}>{children ?? value}</Typography.Text>
    <CopyButton value={value} label={label} copyLabel={copyLabel} />
  </>;
}

// A row can be reused for a different version while the browser is still asking for permission.
export function CopyButton(props: CopyProps) {
  return props.value ? <ClipboardAction key={props.value} {...props} /> : null;
}

function ClipboardAction({ value, label, copyLabel = '复制' + label }: CopyProps) {
  const [status, setStatus] = useState<'idle' | 'writing' | 'copied' | 'manual'>('idle');
  const copied = status === 'copied';
  const title = copied ? '已复制' : copyLabel;

  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setStatus('idle'), 3000);
    return () => window.clearTimeout(timer);
  }, [copied]);

  async function copy() {
    if (status === 'writing') return;
    setStatus('writing');
    try {
      await navigator.clipboard.writeText(value);
      setStatus('copied');
    } catch {
      setStatus('manual');
    }
  }

  return <>
    {/* A copy hint can overlap the previous row's button in compact descriptions. */}
    <Tooltip title={title} styles={{ root: { pointerEvents: 'none' } }}>
      <Button type="link" size="small" aria-label={title} loading={status === 'writing'}
        icon={copied ? <CheckOutlined aria-hidden /> : <CopyOutlined aria-hidden />}
        onClick={event => {
          event.preventDefault();
          event.stopPropagation();
          void copy();
        }} />
    </Tooltip>
    {status === 'manual' && <span role="status" style={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>
      <Typography.Text type="warning">无法自动复制，请选择下方内容手动复制</Typography.Text>
      {lineBreak.test(value)
        ? <Input.TextArea readOnly aria-label={label} value={value} rows={3} onFocus={event => event.target.select()} />
        : <Input readOnly aria-label={label} value={value} onFocus={event => event.target.select()} />}
    </span>}
  </>;
}

const lineBreak = /[\r\n]/;
