import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { DesignProvider } from '../../shared/design/DesignProvider';
import type {
  MessageDelivery,
  MessageEventRule,
  MessageTemplate
} from '../../shared/api/notificationApi';
import { useMessageDeliveries } from './useMessageDeliveries';
import { useMessageTemplates } from './useMessageTemplates';
import { useMessageRules } from './useMessageRules';
import { useMessageChannelAccounts } from './useMessageChannelAccounts';
import { useMessageEmailSettings } from './useMessageEmailSettings';

const upload = vi.hoisted(() => vi.fn());
vi.mock('../../shared/api/fileApi', () => ({ directUploadFile: upload }));

const api = vi.hoisted(() => ({
  listMessageDeliveries: vi.fn(),
  getMessageDelivery: vi.fn(),
  dispatchMessageDelivery: vi.fn(),
  batchDispatchMessageDeliveries: vi.fn(),
  listMessageTemplates: vi.fn(),
  listMessageTemplateVersions: vi.fn(),
  createMessageTemplate: vi.fn(),
  updateMessageTemplate: vi.fn(),
  publishMessageTemplate: vi.fn(),
  deleteMessageTemplate: vi.fn(),
  testMessageTemplate: vi.fn(),
  listMessageEventRules: vi.fn(),
  listTriggerDefinitions: vi.fn(),
  listRecipientLookups: vi.fn(),
  listRecipientStrategies: vi.fn(),
  updateMessageEventRule: vi.fn(),
  createMessageEventRule: vi.fn(),
  testMessageEventRule: vi.fn(),
  disableMessageEventRule: vi.fn(),
  enableMessageEventRule: vi.fn(),
  validateMessageEventRule: vi.fn(),
  estimateRecipientStrategy: vi.fn(),
  listMessageChannelAccounts: vi.fn(),
  createMessageChannelAccount: vi.fn(),
  updateMessageChannelAccount: vi.fn(),
  enableMessageChannelAccount: vi.fn(),
  disableMessageChannelAccount: vi.fn(),
  getEmailSettings: vi.fn(),
  updateEmailSettings: vi.fn(),
  notificationOwnerScope: (item: { tenantId: string | null }) =>
    item.tenantId === null ? 'APP' : 'TENANT'
}));
vi.mock('../../shared/api/notificationApi', () => api);

const page = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};
const delivery: MessageDelivery = {
  id: '101',
  tenantId: '9',
  requestId: '106',
  templateId: '102',
  templateCode: 'notice',
  templateVersion: 1,
  channel: 'INBOX',
  messageType: 'TRANSACTIONAL',
  contentFormat: 'PLAIN_TEXT',
  recipientType: 'SYS_USER',
  recipientId: '103',
  status: 'FAILED',
  bodySnapshot: 'Hello',
  attempts: 1,
  maxAttempts: 3,
  versionNo: '1',
  createdAt: '2026-10-17T01:00:00Z',
  updatedAt: '2026-10-17T01:00:00Z'
};
const template: MessageTemplate = {
  id: '102',
  appId: '2',
  tenantId: null,
  templateCode: 'notice',
  templateName: 'Notice',
  channels: ['INBOX'],
  messageType: 'TRANSACTIONAL',
  contentFormat: 'PLAIN_TEXT',
  languageTag: 'zh-CN',
  version: 1,
  status: 'DRAFT',
  bodyTemplate: 'Hello',
  variablesSchema: '{}',
  configPayload: '{}',
  createdBy: '1',
  updatedBy: '1',
  createdAt: '2026-10-17T01:00:00Z',
  versionNo: '1',
  updatedAt: '2026-10-17T01:00:00Z'
};
const rule: MessageEventRule = {
  id: '104',
  appId: '2',
  tenantId: '9',
  mqBindingCode: null, ruleCode: 'notice',
  ruleName: 'Notice',
  triggerKind: 'EVENT',
  triggerCode: 'notice.created',
  triggerSchemaVersion: 1,
  status: 'DRAFT',
  priority: 0,
  conditionPayload: '{}',
  throttlePolicy: '{}',
  idempotencyPolicy: '{}',
  createdBy: '1',
  updatedBy: '1',
  createdAt: '2026-10-17T01:00:00Z',
  updatedAt: '2026-10-17T01:00:00Z',
  versionNo: '1',
  templateBindings: '[]',
  recipientStrategy: '[]',
  contextEnrichments: '[]',
  publicationVersion: '7',
  draftRevisionId: '105',
  publishedRevisionId: null
};

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<T>((yes, no) => {
    resolve = yes;
    reject = no;
  });
  return { promise, resolve, reject };
}

beforeEach(() => {
  vi.resetAllMocks();
  for (const list of [
    api.listMessageDeliveries,
    api.listMessageTemplates,
    api.listMessageEventRules,
    api.listMessageChannelAccounts
  ])
    list.mockResolvedValue(page);
  for (const list of [
    api.listTriggerDefinitions,
    api.listRecipientLookups,
    api.listRecipientStrategies
  ])
    list.mockResolvedValue([]);
});
afterEach(cleanup);

describe('message feature boundaries', () => {
  it('discards detail results and finalizers after close while a new detail is loading', async () => {
    const oldDetail = deferred<MessageDelivery>();
    const newDetail = deferred<MessageDelivery>();
    api.getMessageDelivery
      .mockReturnValueOnce(oldDetail.promise)
      .mockReturnValueOnce(newDetail.promise);
    const { result } = renderHook(() => useMessageDeliveries(false), {
      wrapper: DesignProvider
    });
    let oldRequest!: Promise<void>;
    act(() => {
      oldRequest = result.current.openDeliveryDetail(delivery);
    });
    act(() => result.current.closeDeliveryDetail());
    let newRequest!: Promise<void>;
    act(() => {
      newRequest = result.current.openDeliveryDetail({
        ...delivery,
        id: '201'
      });
    });
    await act(async () => {
      oldDetail.resolve({ ...delivery, status: 'SENT' });
      await oldRequest;
    });
    expect(result.current.activeDelivery?.id).toBe('201');
    expect(result.current.deliveryDetailLoading).toBe(true);
    await act(async () => {
      newDetail.resolve({ ...delivery, id: '201', status: 'SENT' });
      await newRequest;
    });
    expect(result.current.activeDelivery?.status).toBe('SENT');
    expect(result.current.deliveryDetailLoading).toBe(false);
  });

  it.each([
    ['EMAIL_ATTACHMENT_REQUIRED', '请补齐必填附件的文件变量和业务引用后重试。'],
    ['EMAIL_ATTACHMENT_FORBIDDEN', '无法解析必填邮件附件，请检查文件编码和业务绑定。'],
    ['EMAIL_ATTACHMENT_LIMIT_EXCEEDED', '邮件附件总大小不能超过 15 MB，请移除部分附件后重试。'],
    ['EMAIL_SIGNATURE_REQUIRED', '请启用邮箱账号并在邮件设置中补齐当前正文格式的默认签名。'],
    ['EMAIL_INLINE_IMAGE_FORBIDDEN', '无法解析邮件图片，请检查图片格式和文件绑定。'],
    ['OTHER_ERROR', '模板预览/试发失败，请检查输入后重试。']
  ])('reports %s without exposing raw template or account details', async (code, expected) => {
    const { result } = renderHook(() => useMessageTemplates(false, 'APP'), { wrapper: DesignProvider });
    act(() => result.current.openTemplateTestModal(template));
    api.testMessageTemplate.mockRejectedValueOnce(new ApiError('validation', 'private details', 400, code));
    await act(async () => {
      await expect(result.current.handleTemplateTestSubmit({ variables: {} })).rejects.toThrow(new Error(expected));
    });
    expect(result.current.templateTestOpen).toBe(true);
    expect(result.current.templateTestResult).toBeNull();
    expect(result.current.templateTestSaving).toBe(false);
  });

  it('ignores the old owner catalog when a newer owner query has completed', async () => {
    const oldOwner = deferred<typeof page>();
    api.listMessageTemplates
      .mockReturnValueOnce(oldOwner.promise)
      .mockResolvedValueOnce({
        ...page,
        items: [{ ...template, tenantId: '9', templateName: 'Tenant notice' }],
        total: 1
      });
    const { result, rerender } = renderHook(
      ({ owner }: { owner: 'APP' | 'TENANT' }) =>
        useMessageTemplates(true, owner),
      { initialProps: { owner: 'APP' }, wrapper: DesignProvider }
    );
    rerender({ owner: 'TENANT' });
    await waitFor(() =>
      expect(result.current.templatePage.items[0]?.templateName).toBe(
        'Tenant notice'
      )
    );
    await act(async () => oldOwner.resolve(page));
    expect(result.current.templatePage.items[0]?.templateName).toBe(
      'Tenant notice'
    );
    expect(result.current.loadingTemplates).toBe(false);
  });

  it('retries a partial attachment save on the same application draft without duplicating successful uploads', async () => {
    const created = { ...template, id: '9007199254740993', status: 'DRAFT', version: 7 };
    api.createMessageTemplate.mockResolvedValue(created);
    api.updateMessageTemplate.mockResolvedValue(created);
    upload.mockResolvedValueOnce({ fileCode: 'first' })
      .mockRejectedValueOnce(new Error('upload interrupted'))
      .mockResolvedValueOnce({ fileCode: 'second' });
    const { result } = renderHook(() => useMessageTemplates(true, 'APP'), { wrapper: DesignProvider });
    act(() => result.current.openReviseTemplateModal(template));
    const payload = {
      ownerScope: 'APP' as const, templateName: 'Report', version: 7, configPayload: '{}',
      channels: ['EMAIL' as const], contentFormat: 'HTML' as const, bodyTemplate: 'Body',
      variablesSchema: '{}', messageType: 'TRANSACTIONAL' as const
    };
    const pendingEmailFiles = ['a.txt', 'b.txt'].map((name, index) => ({
      kind: 'STATIC_ATTACHMENT' as const, index, required: true, file: new File([name], name)
    }));
    const save = () => result.current.handleTemplateSubmit(payload, { pendingEmailFiles });
    await act(async () => { await expect(save()).rejects.toThrow(); });
    expect(result.current.templateModalOpen).toBe(true);
    expect(api.updateMessageTemplate).not.toHaveBeenCalled();
    await act(async () => { await save(); });
    expect(api.createMessageTemplate).toHaveBeenCalledTimes(1);
    expect(upload).toHaveBeenCalledTimes(3);
    expect(api.updateMessageTemplate).toHaveBeenCalledWith(created.id,
      expect.objectContaining({ templateCode: template.templateCode, ownerScope: 'APP', version: 7 }));
    const config = JSON.parse(api.updateMessageTemplate.mock.calls[0][1].configPayload);
    expect(config.email.attachments.map((file: { fileCode: string }) => file.fileCode)).toEqual(['first', 'second']);
    expect(result.current.templateModalOpen).toBe(false);
  });

  it('limits a failed enable to the affected owner and allows a retry', async () => {
    api.enableMessageEventRule.mockRejectedValueOnce(new Error('unavailable'));
    const { result, rerender } = renderHook(
      ({ app }) => useMessageRules(true, app ? 'APP' : 'TENANT'),
      { initialProps: { app: true }, wrapper: DesignProvider }
    );
    await act(async () => result.current.handleEnableRule({ ...rule, tenantId: null, status: 'DISABLED' }));
    expect(api.enableMessageEventRule).toHaveBeenCalledWith('104', 'APP');
    expect(result.current.feedbackError).not.toBeNull();
    expect(result.current.enablingRuleId).toBeNull();
    rerender({ app: false });
    expect(result.current.feedbackError).toBeNull();
    rerender({ app: true });
    expect(result.current.feedbackError).toBeNull();
  });

  it('keeps the rule editor and original publication CAS after a failed save', async () => {
    api.updateMessageEventRule.mockRejectedValueOnce(new Error('conflict'));
    const { result } = renderHook(
      () => useMessageRules(false, 'TENANT'),
      { wrapper: DesignProvider }
    );
    act(() => result.current.openEditRuleModal(rule));
    await act(async () => {
      await expect(
        result.current.handleRuleSubmit({
          ownerScope: 'TENANT',
          ruleName: 'Edited notice',
          triggerKind: 'EVENT',
          triggerCode: 'notice.created',
          priority: 0,
          templateBindings: [],
          recipientStrategies: [],
          rateLimitSeconds: 0
        })
      ).rejects.toThrow('rule-save-failed');
    });
    expect(api.updateMessageEventRule).toHaveBeenCalledWith(
      '104',
      {
        ownerScope: 'TENANT',
        ruleName: 'Edited notice',
        triggerKind: 'EVENT',
        triggerCode: 'notice.created',
        priority: 0,
        templateBindings: [],
        recipientStrategies: [],
        rateLimitSeconds: 0
      },
      '7'
    );
    expect(result.current.ruleModalOpen).toBe(true);
    expect(result.current.editingRule?.ruleName).toBe('Notice');
    expect(result.current.saving).toBe(false);
    expect(result.current.feedbackError).not.toBeNull();
  });

  it('does not load configuration catalogs from delivery, channel-account or email owners', async () => {
    const { result } = renderHook(
      () => ({
        delivery: useMessageDeliveries(true),
        channel: useMessageChannelAccounts(true),
        email: useMessageEmailSettings(false)
      }),
      { wrapper: DesignProvider }
    );
    await waitFor(() =>
      expect(result.current.delivery.loadingDeliveries).toBe(false)
    );
    expect(api.listMessageDeliveries).toHaveBeenCalledTimes(1);
    expect(api.listMessageChannelAccounts).toHaveBeenCalledTimes(1);
    expect(api.listMessageTemplates).not.toHaveBeenCalled();
    expect(api.listTriggerDefinitions).not.toHaveBeenCalled();
    expect(api.getEmailSettings).not.toHaveBeenCalled();
  });
});
