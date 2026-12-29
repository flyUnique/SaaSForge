import { Form } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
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
  const { pending: savingEmailSettings, isLocked, run } = useSubmissionLock();
  const [saveResult, setSaveResult] = useState<'saved' | 'failed'>();
  useOverlayFocusRestore(active && (savingEmailSettings || loadingEmailSettings));
  const [emailSettings, setEmailSettings] =
    useState<EmailChannelSettings | null>(null);

  const loadEmailSettings = useCallback(async () => {
    // Re-entering the tab during a write must not replace the draft with a stale GET.
    if (isLocked()) return;
    const isCurrent = requests.begin('emailSettings');
    setSaveResult(undefined);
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
  }, [message, requests, emailSettingsForm, clearError, isLocked]);

  useEffect(() => {
    if (active) void loadEmailSettings();
  }, [active, loadEmailSettings]);

  function handleEmailSettingsSubmit(values: EmailSettingsFormValues) {
    if (!active || loadingEmailSettings || !emailSettings) return;
    return run(async () => {
      const isCurrent = requests.begin('emailSettings');
      clearError();
      setSaveResult(undefined);
      try {
        const updated = await updateEmailSettings({
          defaultSignature: normalizeEmailDefaultSignature(values)
        });
        if (!isCurrent()) return;
        setEmailSettings(updated);
        emailSettingsForm.setFieldsValue(toEmailSettingsFormValues(updated));
        setSaveResult('saved');
      } catch {
        if (isCurrent()) setSaveResult('failed');
      }
    });
  }

  function isSaved() {
    if (saveResult !== 'saved' || !emailSettings) return false;
    const form = emailSettingsForm.getFieldsValue();
    const saved = emailSettings.defaultSignature;
    const images = form.inlineImages ?? [];
    return (form.textTemplate ?? '') === (saved.textTemplate ?? '')
      && (form.htmlTemplate ?? '') === (saved.htmlTemplate ?? '')
      && images.length === (saved.inlineImages?.length ?? 0)
      && images.every((image, index) => image?.fileCode === saved.inlineImages?.[index]?.fileCode
        && image?.cid === saved.inlineImages?.[index]?.cid);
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

  return {
    feedbackError,
    saveFailed: saveResult === 'failed',
    isSaved,
    emailSettingsForm,
    loadingEmailSettings,
    savingEmailSettings,
    emailSettings,
    loadEmailSettings,
    handleEmailSettingsSubmit,
    insertEmailSettingsVariable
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
