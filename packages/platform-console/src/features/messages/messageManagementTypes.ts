import type { FileAsset } from '../../shared/api/fileApi';
import type {
  MessageChannel,
  MessageChannelAccountStatus,
  MessageDeliveryStatus,
  MessageEventRuleStatus,
  MessageTemplateStatus,
  MessageType
} from '../../shared/api/notificationApi';
export type NotificationFileSelection = {
  fileCode?: string;
  file?: FileAsset;
  pendingFile?: File;
};

export type MessageDeliveryFilters = {
  keyword?: string;
  channel?: MessageChannel;
  messageType?: MessageType;
  status?: MessageDeliveryStatus;
};

export type MessageTemplateFilters = {
  keyword?: string;
  channel?: MessageChannel;
  status?: MessageTemplateStatus;
};

export type MessageEventRuleFilters = {
  keyword?: string;
  status?: MessageEventRuleStatus;
};

export type MessageChannelAccountFilters = {
  channel?: MessageChannel;
  keyword?: string;
  status?: MessageChannelAccountStatus;
};

export type MessagePageTabKey =
  | 'send-records'
  | 'templates'
  | 'rules'
  | 'channel-accounts'
  | 'email-settings';

export type EmailSettingsFormValues = {
  textTemplate?: string;
  htmlTemplate?: string;
  inlineImages?: EmailInlineImageFormItem[];
};

export type EmailInlineImageFormItem = NotificationFileSelection & {
  cid?: string;
};

export type EmailSignatureTemplateField = 'textTemplate' | 'htmlTemplate';

export type MessageTemplateModalMode = 'create' | 'edit' | 'view' | 'revise';

export type MessageTemplateSubmitOptions = {
  pendingEmailFiles?: PendingEmailTemplateFileUpload[];
};

export type PendingEmailTemplateFileUpload =
  | {
      kind: 'SIGNATURE_IMAGE';
      index: number;
      cid: string;
      file: File;
    }
  | {
      kind: 'STATIC_ATTACHMENT';
      index: number;
      file: File;
      displayName?: string;
      required: boolean;
    };
