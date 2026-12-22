import type { ConfirmActionOptions } from '../../shared/design/useFeedback';
import { Alert, Checkbox, Form, Input, Select, Space } from 'antd';
import type { FormInstance } from 'antd';
import { useEffect, useState } from 'react';

import { listDingTalkGroups } from '../../shared/api/notificationApi';
import type {
  DingTalkGroupOption,
  MessageChannel,
  MessageTemplateTestPayload
} from '../../shared/api/notificationApi';
import { channelOptions } from './messageCatalog';
import { NotificationHttpTargetSelect } from './NotificationHttpTargetSelect';

export type NotificationTestTargetFormValues = {
  liveSend: boolean;
  testChannel?: MessageChannel;
  phoneCountryCode: string;
  phoneLocalNumber?: string;
  emailAddress?: string;
  channelAccountId?: string;
  testSignName?: string;
};

type NotificationTestTargetFieldsProps<T extends NotificationTestTargetFormValues> = {
  form: FormInstance<T>;
  open: boolean;
  allowedChannels: MessageChannel[];
  liveSend: boolean;
  testChannel?: MessageChannel;
  liveSendDisabledReason?: string;
};

const PHONE_COUNTRY_OPTIONS = [
  { label: '+86 中国大陆', value: '+86' },
  { label: '+852 香港', value: '+852' }
];

const PHONE_PLACEHOLDERS: Record<string, string> = {
  '+86': '15850570616（无需手输 +86）',
  '+852': '51234567（无需手输 +852）'
};

export function NotificationTestTargetFields<T extends NotificationTestTargetFormValues>({
  form,
  open,
  allowedChannels,
  liveSend,
  testChannel,
  liveSendDisabledReason
}: NotificationTestTargetFieldsProps<T>) {
  const [dingTalkGroups, setDingTalkGroups] = useState<DingTalkGroupOption[]>([]);
  const [dingTalkLoading, setDingTalkLoading] = useState(false);
  const [dingTalkError, setDingTalkError] = useState<string>();
  const phoneCountryCode = Form.useWatch('phoneCountryCode', form) || '+86';

  useEffect(() => {
    if (!open || !liveSend || testChannel !== 'DINGTALK') {
      return;
    }
    let cancelled = false;
    setDingTalkLoading(true);
    setDingTalkError(undefined);
    listDingTalkGroups()
      .then((groups) => {
        if (!cancelled) {
          setDingTalkGroups(groups);
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setDingTalkGroups([]);
          setDingTalkError(error instanceof Error ? error.message : '钉钉群加载失败');
        }
      })
      .finally(() => {
        if (!cancelled) {
          setDingTalkLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [liveSend, open, testChannel]);

  return (
    <>
      <Form.Item name="liveSend" valuePropName="checked">
        <Checkbox
          disabled={Boolean(liveSendDisabledReason)}
          onChange={(event) => {
            if (!event.target.checked) {
              form.setFieldValue('testChannel' as never, undefined);
              clearNotificationTestTarget(form);
            }
          }}
        >
          真实发送到测试通道
        </Checkbox>
      </Form.Item>
      {liveSendDisabledReason ? (
        <Alert type="info" showIcon message={liveSendDisabledReason} style={{ marginBottom: 12 }} />
      ) : null}

      {liveSend ? (
        <>
          <Form.Item
            label="测试通道"
            name="testChannel"
            rules={[{ required: true, message: '请选择测试通道' }]}
          >
            <Select
              placeholder="请选择测试通道"
              options={channelOptions.filter((option) => allowedChannels.includes(option.value))}
              onChange={() => clearNotificationTestTarget(form)}
            />
          </Form.Item>

          {testChannel === 'SMS' ? (
            <>
              <Alert
                type="warning"
                showIcon
                style={{ marginBottom: 12 }}
                message="请确认规则绑定的是与号码区域匹配的模板。香港号码需使用国际直发模板。"
              />
              <Form.Item label="测试手机号" required>
                <Space.Compact style={{ width: '100%' }}>
                  <Form.Item name="phoneCountryCode" noStyle rules={[{ required: true }]}>
                    <Select aria-label="电话国家或地区代码" style={{ width: 150 }} options={PHONE_COUNTRY_OPTIONS} />
                  </Form.Item>
                  <Form.Item
                    name="phoneLocalNumber"
                    noStyle
                    rules={[
                      { required: true, message: '请填写手机号' },
                      {
                        validator: async (_, value) => {
                          const country = form.getFieldValue('phoneCountryCode' as never) as string;
                          if (!/^\+[1-9]\d{1,14}$/.test(normalizeTestPhone(country, value))) {
                            throw new Error(
                              country === '+852'
                                ? '请输入有效香港手机号，如 51234567'
                                : '请输入有效手机号，如 15850570616'
                            );
                          }
                        }
                      }
                    ]}
                  >
                    <Input aria-label="接收手机号码" placeholder={PHONE_PLACEHOLDERS[phoneCountryCode] ?? PHONE_PLACEHOLDERS['+86']} />
                  </Form.Item>
                </Space.Compact>
              </Form.Item>
              <Form.Item label="短信签名（可选）" name="testSignName">
                <Input placeholder="例如：云帐房" allowClear />
              </Form.Item>
            </>
          ) : null}

          {testChannel === 'EMAIL' ? (
            <Form.Item
              label="测试邮箱"
              name="emailAddress"
              rules={[
                { required: true, message: '请填写测试邮箱' },
                { type: 'email', message: '请输入有效邮箱地址' }
              ]}
            >
              <Input type="email" placeholder="qa@example.com" allowClear />
            </Form.Item>
          ) : null}

          {testChannel === 'DINGTALK' ? (
            <>
              {dingTalkError ? (
                <Alert
                  type="error"
                  showIcon
                  style={{ marginBottom: 12 }}
                  message="钉钉群加载失败"
                  description={dingTalkError}
                />
              ) : null}
              <Form.Item
                label="测试钉钉群"
                name="channelAccountId"
                rules={[{ required: true, message: '请选择测试钉钉群' }]}
              >
                <Select
                  showSearch
                  loading={dingTalkLoading}
                  placeholder="请选择已启用的钉钉群"
                  optionFilterProp="label"
                  options={dingTalkGroups.map((group) => ({
                    value: group.accountId,
                    label: `${group.groupName}（${group.groupCode}）${group.robotName ? ` · ${group.robotName}` : ''}`
                  }))}
                  notFoundContent={dingTalkLoading ? '加载中...' : '暂无已启用的钉钉群'}
                />
              </Form.Item>
            </>
          ) : null}

          {testChannel === 'HTTP_CALLBACK' ? <Form.Item label="HTTP 回调目标" name="channelAccountId" rules={[{ required: true, message: '请选择 HTTP 回调目标' }]}>
            <NotificationHttpTargetSelect />
          </Form.Item> : null}

          {testChannel === 'INBOX' ? (
            <Alert type="info" showIcon message="发送给当前登录后台用户" />
          ) : null}
        </>
      ) : null}
    </>
  );
}

export function clearNotificationTestTarget<T extends NotificationTestTargetFormValues>(form: FormInstance<T>) {
  form.setFieldsValue({
    phoneCountryCode: '+86',
    phoneLocalNumber: undefined,
    emailAddress: undefined,
    channelAccountId: undefined,
    testSignName: undefined
  } as never);
}

export function buildNotificationTestRecipient(
  values: NotificationTestTargetFormValues
): Pick<MessageTemplateTestPayload, 'testChannel' | 'testRecipient' | 'testSignName'> {
  if (!values.liveSend || !values.testChannel) {
    return {};
  }
  if (values.testChannel === 'SMS') {
    return {
      testChannel: values.testChannel,
      testRecipient: {
        phoneNumber: normalizeTestPhone(values.phoneCountryCode, values.phoneLocalNumber)
      },
      testSignName: values.testSignName?.trim() || undefined
    };
  }
  if (values.testChannel === 'EMAIL') {
    return {
      testChannel: values.testChannel,
      testRecipient: { emailAddress: values.emailAddress?.trim() }
    };
  }
  if (values.testChannel === 'DINGTALK' || values.testChannel === 'HTTP_CALLBACK') {
    return {
      testChannel: values.testChannel,
      testRecipient: { channelAccountId: values.channelAccountId }
    };
  }
  return { testChannel: values.testChannel };
}

export function notificationLiveSendConfirmConfig(
  channel: MessageChannel,
  subject: 'template' | 'rule'
): Pick<ConfirmActionOptions, 'title' | 'content' | 'okText' | 'cancelText'> {
  return {
    title: subject === 'template' ? '确认模板真实试发？' : '确认规则链路真实发送？',
    content: `将通过 ${channel} 创建真实消息请求和投递记录，但不会修改${subject === 'template' ? '模板状态' : '规则配置'}。`,
    okText: '确认发送',
    cancelText: '取消'
  };
}

function normalizeTestPhone(countryCode: string, localNumber?: string): string {
  const local = localNumber?.trim().replace(/[\s-]/g, '') ?? '';
  if (!local) {
    return '';
  }
  if (local.startsWith('+')) {
    return local;
  }
  if (local.startsWith('86') && local.length === 13) {
    return `+${local}`;
  }
  return `${countryCode.trim() || '+86'}${local}`;
}
