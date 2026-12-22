import { MarkdownContent } from '../../shared/ui/MarkdownContent/MarkdownContent';
import type { ImAvailability } from '../../entities/im/catalog';
import { ImMessageOperations } from './ImMessageOperations';
import { Alert, Button, Tag, Typography } from 'antd';
import { forwardRef, memo, type ComponentPropsWithoutRef } from 'react';
import type { ImMember, ImMessage } from '../../entities/im/messages';
import { ImAttachmentPreview, ImCitationSource } from './ImMessageSources';
import { senderLabel } from './imUi';
import { RobotOutlined, UserOutlined } from '@ant-design/icons';
import { imMessageText } from './imHelpers';

type ImMessageCardProps = ComponentPropsWithoutRef<'article'> & {
  message: ImMessage; members: ReadonlyMap<string, ImMember>; canReply: boolean; onReply: (id: string) => void; availability?: ImAvailability; userId?: string; responseStatus?: string;
};

export const ImMessageCard = memo(forwardRef<HTMLElement, ImMessageCardProps>(function ImMessageCard(
  { message, members, canReply, onReply, availability, userId, responseStatus, ...rootProps }, ref
) {
  const sender = senderLabel(message.senderId, members, message.role);
  return <article {...rootProps} ref={ref} data-message-id={message.id} className={`im-message${message.role === 'BOT' ? ' im-message--bot' : ''}${message.senderId === userId ? ' im-message--own' : ''}`} aria-label={`${sender}的消息`}>
    <span className="im-message-avatar" aria-hidden="true">{message.role === 'BOT' ? <RobotOutlined /> : <UserOutlined />}</span>
    <div className="im-message-content">
    <div className="im-message-heading"><Typography.Text strong>{sender}</Typography.Text>
      <Tag>{message.visibility === 'PUBLIC' ? '会话公开' : '收件人私密'}</Tag>
      {message.visibility === 'RECIPIENT' && message.recipientId && <Tag>收件人：{senderLabel(message.recipientId, members, 'USER')}</Tag>}
      {message.draft && <Tag color="orange">暂存，未发布</Tag>}
      {message.replyToId && <Tag>回复消息 · {message.replyToId.slice(-6)}</Tag>}
      <time dateTime={message.createdAt}>{message.createdAt}</time>
    </div>
    <div className="im-message-body">{message.contentStatus === 'UNAVAILABLE' ? <Alert message="消息内容当前不可访问" type="warning" /> : message.content?.parts.map((part, index) => {
      if (part.kind === 'TEXT') return <MarkdownContent key={index} text={imMessageText(part.text ?? '', message.role)} />;
      if (part.kind === 'CITATION') return <ImCitationSource key={[message.conversationId, message.id, index, part.referenceId].join(':')}
        conversationId={message.conversationId} referenceId={part.referenceId!} index={index} />;
      if (part.kind === 'ATTACHMENT') return <ImAttachmentPreview
        key={JSON.stringify([message.conversationId, message.id, index, part.fileCode, part.fileId, part.bizType, part.bizId, part.filename])}
        part={part} />;
      return <Tag key={index}>审批事项，等待有权限的审核人处理</Tag>;
    })}</div>
    {responseStatus && <p className="im-message-progress" role="status">{responseStatus}</p>}
    <div className="im-message-actions">{canReply && !message.draft && <Button type="text" onClick={() => onReply(message.id)}>回复此消息</Button>}
    {availability && userId && <ImMessageOperations message={message} userId={userId} canReadFeedback={availability.canReadFeedback} canWriteFeedback={availability.canWriteFeedback} canReadDiagnostics={availability.canReadDiagnostics} />}
    </div>
    </div>
  </article>;
}));
