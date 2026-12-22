import { forwardRef, type ComponentPropsWithoutRef } from 'react';
import { LoadingOutlined, RobotOutlined } from '@ant-design/icons';
import { MarkdownContent } from '../../shared/ui/MarkdownContent/MarkdownContent';
import type { ImProvisional } from './imTimeline';
import { imProvisionalText } from './imResponsePresentation';

export const ImResponsePreview = forwardRef<HTMLElement, ComponentPropsWithoutRef<'article'> & { value: ImProvisional }>(
  function ImResponsePreview({ value, ...rootProps }, ref) {
  const active = value.status === 'STREAMING' || value.status === 'WAITING_MESSAGE';
  const text = value.verified && active ? imProvisionalText(value.text) : '';
  const label = !value.verified ? '正在确认内容' : value.status === 'WAITING_MESSAGE' ? '回复正在同步'
    : value.status === 'STREAMING' ? '正在回复' : value.status === 'SOURCE_UNAVAILABLE' ? '内容已撤回'
      : value.status === 'EXPIRED' ? '预览已过期' : '回复已中断';
  return <article {...rootProps} ref={ref} className="im-message im-message--bot im-response-preview" aria-label="Agent 回复预览">
    <span className="im-message-avatar" aria-hidden="true"><RobotOutlined /></span>
    <div className="im-message-content">
      <div className="im-message-heading"><strong>Agent</strong><span className="im-response-status" role="status">
        {active && !value.verificationError && <LoadingOutlined aria-hidden="true" />} {label}
      </span></div>
      {text && <div className="im-message-body"><MarkdownContent text={text} /></div>}
      {value.verificationError && <p className="im-response-warning" role="alert">{value.verificationError}</p>}
    </div>
  </article>;
});
