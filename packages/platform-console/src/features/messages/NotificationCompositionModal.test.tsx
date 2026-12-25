import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { NotificationCompositionModal } from './NotificationCompositionModal';
import type { NotificationCompositionModalProps } from './NotificationCompositionModal';
import type {
  MessageEventRule,
  MessageEventRuleValidationResult,
  RecipientStrategyDefinition
} from '../../shared/api/notificationApi';

const directory = vi.hoisted(() => ({
  listEmployeeOrganizations: vi.fn(),
  listRoles: vi.fn(),
  listOrgUnits: vi.fn(),
  listDingTalkGroups: vi.fn()
}));
const auth = vi.hoisted(() => ({
  sessionVersion: 'A',
  me: {
    dataScopes: [
      { resourceCode: 'iam:role', scopeType: 'ALL' },
      { resourceCode: 'notification:message', scopeType: 'ALL' }
    ]
  },
  permissionsSet: new Set<string>(),
  rolesSet: new Set<string>(),
  isAuthenticated: true
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => auth }));
vi.mock('../../shared/api/iamApi', () => directory);
vi.mock('../../shared/api/notificationApi', async () => ({
  ...(await vi.importActual<typeof import('../../shared/api/notificationApi')>('../../shared/api/notificationApi')),
  listDingTalkGroups: directory.listDingTalkGroups,
  listNotificationDeliveryOptions: vi.fn().mockResolvedValue({
    mode: 'THREAD',
    canSelectTarget: false,
    defaultState: 'UNCONFIGURED',
    items: [],
    pageNo: 1,
    pageSize: 20,
    total: 0
  })
}));

function strategy(strategyType: string): RecipientStrategyDefinition {
  return {
    strategyType,
    displayName: strategyType,
    sourceModule: 'fixture',
    supportedChannels: ['INBOX'],
    defaultChannels: ['INBOX'],
    configSchema: {},
    requiresBizReference: false,
    defaultConfigPayload: {},
    configUiSchema: {},
    applicableTriggers: [],
    examples: [],
    warnings: []
  };
}
function rule(id: string, entries: Array<[string, Record<string, unknown>]>): MessageEventRule {
  return {
    mqBindingCode: null,
    id,
    appId: '2',
    tenantId: null,
    ruleCode: 'rule-' + id,
    ruleName: 'Rule ' + id,
    triggerKind: 'EVENT',
    triggerCode: 'test',
    triggerSchemaVersion: 1,
    status: 'ENABLED',
    priority: 1,
    conditionPayload: '{}',
    recipientStrategy: JSON.stringify(
      entries.map(([strategyType, configPayload]) => ({
        strategyType,
        configPayload,
        channels: ['INBOX'],
        required: true
      }))
    ),
    templateBindings: JSON.stringify([{ channel: 'INBOX', templateCode: 'inbox', required: true }]),
    throttlePolicy: '{}',
    idempotencyPolicy: '{}',
    createdBy: '1',
    updatedBy: '1',
    createdAt: '',
    updatedAt: '',
    versionNo: '1',
    publicationVersion: '2',
    draftRevisionId: null,
    publishedRevisionId: '102'
  };
}

function props(editingRule: MessageEventRule | null): NotificationCompositionModalProps {
  return {
    ownerScope: 'TENANT',
    open: true,
    saving: false,
    editingRule,
    onSubmit: vi.fn(),
    onCancel: vi.fn(),
    recipientStrategies: ['CUSTOM', 'IAM_AUDIENCE', 'FIXED_RECIPIENTS'].map(strategy),
    triggerDefinitions: [
      {
        kind: 'EVENT',
        code: 'test',
        displayName: 'Test event',
        sourceModule: 'fixture',
        schemaVersion: 1,
        fields: [],
        templateVariables: [],
        eventPayloadVariables: [],
        conditionFields: [],
        recommendedStrategyTypes: [],
        sampleVariables: {},
        availableContextEnrichers: [],
        resolvedTemplateVariables: []
      }
    ],
    publishedTemplateOptions: []
  };
}
async function openRecipients() {
  fireEvent.click(await screen.findByRole('tab', { name: '收件人策略' }));
}
beforeEach(() => {
  vi.clearAllMocks();
  auth.permissionsSet = new Set(['iam:role:read', 'notification:message:manage', 'notification:message:read']);
  directory.listEmployeeOrganizations.mockResolvedValue({ items: [] });
  directory.listRoles.mockResolvedValue([]);
  directory.listOrgUnits.mockResolvedValue([]);
  directory.listDingTalkGroups.mockResolvedValue([]);
});
afterEach(cleanup);

describe('notification composition', () => {
  it('keeps the channel list open when the user moves on immediately after choosing a strategy', async () => {
    render(<NotificationCompositionModal {...props(rule('101', [['CUSTOM', {}]]))} />);
    await openRecipients();
    const type = await screen.findByRole('combobox', { name: /策略类型/ });
    const channel = screen.getByRole('combobox', { name: /渠道/ });
    const open = (field: HTMLElement) => {
      act(() => field.focus());
      fireEvent.keyDown(field, { key: 'ArrowDown', which: 40, keyCode: 40 });
    };
    open(type);
    const option = await screen.findByTitle('FIXED_RECIPIENTS (FIXED_RECIPIENTS)');
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldClearNativeTimers: true });
    try {
      fireEvent.mouseDown(option);
      fireEvent.click(option);
      open(channel);
      expect(channel).toHaveFocus();
      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(channel).toHaveFocus();
      expect(channel).toHaveAttribute('aria-expanded', 'true');
    } finally {
      vi.useRealTimers();
    }
  });

  it('saves the surviving recipient configuration after deleting an earlier strategy', async () => {
    const options = props(
      rule('101', [
        ['IAM_AUDIENCE', { userIds: ['101'] }],
        ['IAM_AUDIENCE', { userIds: ['202'] }]
      ])
    );
    render(<NotificationCompositionModal {...options} />);
    await openRecipients();
    fireEvent.click(screen.getAllByRole('button', { name: /删\s*除/ })[0]);
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() =>
      expect(options.onSubmit).toHaveBeenCalledWith(
        expect.objectContaining({
          recipientStrategies: [
            expect.objectContaining({ configPayload: expect.objectContaining({ userIds: ['202'] }) })
          ]
        })
      )
    );
  });

  it('preserves unfinished JSON in a surviving strategy across deletion and equivalent prop refreshes', async () => {
    const options = props(
      rule('101', [
        ['CUSTOM', {}],
        ['CUSTOM', {}]
      ])
    );
    const view = render(<NotificationCompositionModal {...options} />);
    await openRecipients();
    fireEvent.click(screen.getAllByRole('button', { name: '新增配置项' })[1]);
    fireEvent.change(screen.getByLabelText('策略2配置键 1'), { target: { value: 'draft-key' } });
    fireEvent.click(screen.getAllByRole('button', { name: /删\s*除/ })[0]);
    expect(screen.getByLabelText('策略1配置键 1')).toHaveValue('draft-key');
    view.rerender(<NotificationCompositionModal {...options} editingRule={{ ...options.editingRule! }} />);
    expect(screen.getByLabelText('策略1配置键 1')).toHaveValue('draft-key');
  });

  it('does not submit or display validation from a previous rule after a switch', async () => {
    const options = props(rule('101', [['CUSTOM', {}]]));
    let allow!: () => void;
    options.onValidate = vi.fn(
      () =>
        new Promise<MessageEventRuleValidationResult>((resolve) => {
          allow = () => resolve({ valid: true, issues: [], warnings: [] });
        })
    );
    const view = render(<NotificationCompositionModal {...options} />);
    fireEvent.click(await screen.findByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(options.onValidate).toHaveBeenCalledOnce());
    view.rerender(<NotificationCompositionModal {...options} editingRule={rule('202', [['CUSTOM', {}]])} />);
    await act(async () => allow());
    expect(options.onSubmit).not.toHaveBeenCalled();
    expect(screen.getByLabelText('规则名称')).toHaveValue('Rule 202');
  });

  it('loads only the selected directory, keeps good options on partial failure, and retries on demand', async () => {
    directory.listRoles.mockRejectedValueOnce(new Error('not ready'));
    directory.listEmployeeOrganizations.mockResolvedValue({
      items: [{ status: 'ACTIVE', userId: '99', displayName: 'Alpha' }]
    });
    const options = props(rule('101', [['IAM_AUDIENCE', { userIds: ['99'] }]]));
    render(<NotificationCompositionModal {...options} />);
    await openRecipients();
    expect(directory.listDingTalkGroups).not.toHaveBeenCalled();
    expect(await screen.findByText('Alpha')).toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: '重试加载受众' }));
    await waitFor(() => expect(directory.listRoles).toHaveBeenCalledTimes(2));
    expect(directory.listEmployeeOrganizations).toHaveBeenCalledOnce();
    expect(directory.listOrgUnits).toHaveBeenCalledOnce();
  });

  it('does not request IAM data without directory permission or drop the configured IDs', async () => {
    auth.permissionsSet.delete('iam:role:read');
    const options = props(rule('101', [['IAM_AUDIENCE', { userIds: ['99'] }]]));
    render(<NotificationCompositionModal {...options} />);
    await openRecipients();
    expect(directory.listEmployeeOrganizations).not.toHaveBeenCalled();
    expect(screen.getByText(/无权读取.*受众/)).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() =>
      expect(options.onSubmit).toHaveBeenCalledWith(
        expect.objectContaining({
          recipientStrategies: [
            expect.objectContaining({ configPayload: expect.objectContaining({ userIds: ['99'] }) })
          ]
        })
      )
    );
  });

  it('prevents a previously validated draft from saving after management permission is withdrawn', async () => {
    const options = props(rule('101', [['CUSTOM', {}]]));
    let finish!: () => void;
    options.onValidate = () =>
      new Promise((resolve) => {
        finish = () => resolve({ valid: true, issues: [], warnings: [] });
      });
    const view = render(<NotificationCompositionModal {...options} />);
    fireEvent.change(await screen.findByLabelText('规则名称'), { target: { value: 'unsaved' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(finish).toBeTypeOf('function'));
    auth.permissionsSet.delete('notification:message:manage');
    view.rerender(<NotificationCompositionModal {...options} />);
    await act(async () => finish());
    expect(options.onSubmit).not.toHaveBeenCalled();
    expect(screen.getByLabelText('规则名称')).toHaveValue('unsaved');
    expect(screen.getByLabelText('规则名称')).toBeDisabled();
    expect(screen.queryByRole('button', { name: '保存草稿' })).toBeNull();
  });

  it('appends later employee pages without dropping the first selected directory item', async () => {
    directory.listEmployeeOrganizations
      .mockResolvedValueOnce({ items: [{ status: 'ACTIVE', userId: '99', displayName: 'Alpha' }], hasNext: true })
      .mockResolvedValueOnce({ items: [{ status: 'ACTIVE', userId: '150', displayName: 'Beta' }], hasNext: false });
    render(<NotificationCompositionModal {...props(rule('101', [['IAM_AUDIENCE', { userIds: ['99'] }]]))} />);
    await openRecipients();
    fireEvent.click(await screen.findByRole('button', { name: '加载更多用户' }));
    await waitFor(() =>
      expect(directory.listEmployeeOrganizations).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 2 }))
    );
    fireEvent.mouseDown(screen.getByRole('combobox', { name: '指定用户' }));
    expect(await screen.findByText('Beta')).toBeInTheDocument();
    expect(screen.getAllByText('Alpha').length).toBeGreaterThan(0);
  });

  it('keeps only the latest group search and retries the failed keyword', async () => {
    let late!: () => void;
    directory.listDingTalkGroups
      .mockResolvedValueOnce([])
      .mockReturnValueOnce(
        new Promise((resolve) => {
          late = () => resolve([{ groupName: 'Previous', groupCode: 'old' }]);
        })
      )
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce([{ groupName: 'Current', groupCode: 'new' }]);
    render(
      <NotificationCompositionModal
        {...props(
          rule('101', [
            [
              'FIXED_RECIPIENTS',
              {
                recipients: [{ recipientType: 'DINGTALK_GROUP', recipientId: '', channels: ['DINGTALK'] }]
              }
            ]
          ])
        )}
      />
    );
    await openRecipients();
    const select = screen.getByRole('combobox', { name: '收件人' });
    fireEvent.mouseDown(select);
    fireEvent.change(select, { target: { value: 'o' } });
    fireEvent.change(select, { target: { value: 'new' } });
    fireEvent.click(await screen.findByRole('button', { name: '重试加载候选' }));
    expect(directory.listDingTalkGroups).toHaveBeenLastCalledWith({ keyword: 'new' });
    await act(async () => late());
    expect(await screen.findByText('Current · new')).toBeInTheDocument();
    expect(screen.queryByText('Previous · old')).toBeNull();
  });

  it('discards a late estimate when the audience has been edited', async () => {
    const options = props(rule('101', [['IAM_AUDIENCE', { roleIds: ['55'] }]]));
    let finish!: () => void;
    options.onEstimateRecipientStrategy = () =>
      new Promise((resolve) => {
        finish = () => resolve({ strategyType: 'IAM_AUDIENCE', totalCount: 99, samples: [], truncated: false });
      });
    render(<NotificationCompositionModal {...options} />);
    await openRecipients();
    fireEvent.click(screen.getByRole('button', { name: '预估人数' }));
    fireEvent.click(screen.getByRole('switch', { name: '包含下级组织' }));
    await act(async () => finish());
    expect(screen.queryByText('预计 99 人')).toBeNull();
  });
});
