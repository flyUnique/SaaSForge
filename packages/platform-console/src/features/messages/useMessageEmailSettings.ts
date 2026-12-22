import { Form } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import type {
  EmailSettingsFormValues,
  EmailInlineImageFormItem,
  EmailSignatureTemplateField,
  NotificationFileSelection
} from './messageManagementTypes';
import {
  getEmailSettings,
  updateEmailSettings
} from '../../shared/api/notificationApi';
import type {
  EmailChannelSettings,
  EmailInlineImage
} from '../../shared/api/notificationApi';
import { blankToUndefined } from './messageObjectValues';
import {
  generateCid,
  insertCidImage,
  normalizeCid
} from './emailInlineImageHelpers';

/** Owns EmailSettings queries, editor state and explicit user mutations. */
export function useMessageEmailSettings(active: boolean) {
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [emailSettingsForm] = Form.useForm<EmailSettingsFormValues>();
  const [loadingEmailSettings, setLoadingEmailSettings] = useState(false);
  const [savingEmailSettings, setSavingEmailSettings] = useState(false);
  const [emailSettings, setEmailSettings] =
    useState<EmailChannelSettings | null>(null);

  const loadEmailSettings = useCallback(async () => {
    const isCurrent = requests.begin('loadEmailSettings');
    setLoadingEmailSettings(true);
    try {
      const nextSettings = await getEmailSettings();
      if (!isCurrent()) return;
      setEmailSettings(nextSettings);
      emailSettingsForm.setFieldsValue(toEmailSettingsFormValues(nextSettings));
    } catch {
      if (!isCurrent()) return;
      message.error('邮件设置加载失败');
    } finally {
      if (isCurrent()) {
        setLoadingEmailSettings(false);
      }
    }
  }, [message, requests, emailSettingsForm]);

  useEffect(() => {
    if (active) void loadEmailSettings();
  }, [active, loadEmailSettings]);

  async function handleEmailSettingsSubmit(values: EmailSettingsFormValues) {
    setSavingEmailSettings(true);
    try {
      const nextSettings = await updateEmailSettings({
        defaultSignature: normalizeEmailDefaultSignature(values)
      });
      setEmailSettings(nextSettings);
      emailSettingsForm.setFieldsValue(toEmailSettingsFormValues(nextSettings));
      message.success('邮件设置已保存');
    } catch {
      message.error('邮件设置保存失败');
      throw new Error('email-settings-save-failed');
    } finally {
      setSavingEmailSettings(false);
    }
  }

  function insertEmailSettingsVariable(
    fieldName: EmailSignatureTemplateField,
    variableName: string
  ) {
    const currentValue = emailSettingsForm.getFieldValue(fieldName) ?? '';
    emailSettingsForm.setFieldValue(
      fieldName,
      `${currentValue}{{${variableName}}}`
    );
  }

  function handleEmailSettingsInlineImageSelection(
    index: number,
    selection: NotificationFileSelection
  ) {
    const inlineImages = emailSettingsForm.getFieldValue('inlineImages') ?? [];
    const current = inlineImages[index] ?? {};
    const existingCids = inlineImages.flatMap(
      (item: EmailInlineImageFormItem, itemIndex: number) => {
        const cid = itemIndex === index ? undefined : normalizeCid(item.cid);
        return cid ? [cid] : [];
      }
    );
    const filename =
      selection.file?.originalFilename ??
      selection.pendingFile?.name ??
      selection.fileCode ??
      current.fileCode;
    const cid =
      normalizeCid(current.cid) ?? generateCid(filename, existingCids);
    emailSettingsForm.setFieldValue(['inlineImages', index], {
      ...current,
      ...selection,
      cid
    });
  }

  function insertEmailSettingsInlineImage(index: number) {
    const inlineImages = emailSettingsForm.getFieldValue('inlineImages') ?? [];
    const current = inlineImages[index] as EmailInlineImageFormItem | undefined;
    if (!current) {
      return;
    }
    const existingCids = inlineImages.flatMap(
      (item: EmailInlineImageFormItem, itemIndex: number) => {
        const cid = itemIndex === index ? undefined : normalizeCid(item.cid);
        return cid ? [cid] : [];
      }
    );
    const filename =
      current.file?.originalFilename ??
      current.pendingFile?.name ??
      current.fileCode ??
      'signature-image';
    const cid =
      normalizeCid(current.cid) ?? generateCid(filename, existingCids);
    emailSettingsForm.setFieldValue(['inlineImages', index, 'cid'], cid);
    emailSettingsForm.setFieldValue(
      'htmlTemplate',
      insertCidImage(
        emailSettingsForm.getFieldValue('htmlTemplate'),
        cid,
        filename
      )
    );
  }

  return {
    feedbackError,
    emailSettingsForm,
    loadingEmailSettings,
    savingEmailSettings,
    emailSettings,
    loadEmailSettings,
    handleEmailSettingsSubmit,
    insertEmailSettingsVariable,
    handleEmailSettingsInlineImageSelection,
    insertEmailSettingsInlineImage
  };
}

function toEmailSettingsFormValues(
  settings: EmailChannelSettings
): EmailSettingsFormValues {
  return {
    textTemplate: settings.defaultSignature.textTemplate,
    htmlTemplate: settings.defaultSignature.htmlTemplate,
    inlineImages: settings.defaultSignature.inlineImages ?? []
  };
}

function normalizeEmailDefaultSignature(values: EmailSettingsFormValues) {
  return {
    textTemplate: blankToUndefined(values.textTemplate),
    htmlTemplate: blankToUndefined(values.htmlTemplate),
    inlineImages: normalizeEmailInlineImages(values.inlineImages)
  };
}

function normalizeEmailInlineImages(
  items?: EmailInlineImageFormItem[]
): EmailInlineImage[] {
  return (items ?? []).flatMap<EmailInlineImage>((item) => {
    const cid = blankToUndefined(item.cid);
    const fileCode = blankToUndefined(item.fileCode);
    return cid && fileCode ? [{ cid, fileCode }] : [];
  });
}
