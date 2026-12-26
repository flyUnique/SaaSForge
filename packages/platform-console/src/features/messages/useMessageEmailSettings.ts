import { Form, type FormProps, type InputRef } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import type {
  EmailSettingsFormValues,
  EmailInlineImageFormItem,
  EmailSignatureTemplateField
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
import { insertCidImage, selectInlineImage } from './emailInlineImageHelpers';

export const emailSignatureVariableNames = ['senderName', 'senderAddress', 'providerCode'];

export async function validateEmailSignatureVariables(_: unknown, value?: string) {
  for (const [, variable] of (value ?? '').matchAll(/\{\{([^{}]+)}}/g)) {
    if (!emailSignatureVariableNames.includes(variable)) {
      throw new Error(`签名不支持变量 ${variable}，可用变量为 ${emailSignatureVariableNames.join('、')}`);
    }
  }
}

/** Owns EmailSettings queries, editor state and explicit user mutations. */
export function useMessageEmailSettings(active: boolean) {
  const requests = useRequestEpoch();
  const { message, feedbackError, clearError } = usePageFeedback();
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
      clearError();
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
  }, [message, requests, emailSettingsForm, clearError]);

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

  const revealEmailSettingsErrors: FormProps<EmailSettingsFormValues>['onFinishFailed'] = ({ errorFields }) => {
    for (const { name } of errorFields) {
      if (name[0] !== 'inlineImages' || name[2] !== 'cid') continue;
      const field: InputRef | undefined = emailSettingsForm.getFieldInstance(name);
      const details = field?.input?.closest('details');
      if (details) details.open = true;
    }
  };

  function insertEmailSettingsInlineImage(index: number) {
    const images: EmailInlineImageFormItem[] = emailSettingsForm.getFieldValue('inlineImages') ?? [];
    const current = images[index];
    if (!current?.fileCode) {
      void emailSettingsForm.validateFields([['inlineImages', index]]).catch(() =>
        emailSettingsForm.scrollToField(['inlineImages', index], { focus: true })
      );
      return;
    }
    const { cid } = selectInlineImage(images, index, current);
    if (!cid) return;
    emailSettingsForm.setFieldValue(['inlineImages', index, 'cid'], cid);
    emailSettingsForm.setFieldValue(
      'htmlTemplate',
      insertCidImage(emailSettingsForm.getFieldValue('htmlTemplate'), cid, current.file?.originalFilename ?? current.fileCode)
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
    revealEmailSettingsErrors,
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
