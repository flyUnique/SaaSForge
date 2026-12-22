import { Form } from 'antd';
import { useMemo, useState } from 'react';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type { MessageChannelAccountFilters } from './messageManagementTypes';
import {
  createMessageChannelAccount,
  disableMessageChannelAccount,
  enableMessageChannelAccount,
  listMessageChannelAccounts,
  updateMessageChannelAccount
} from '../../shared/api/notificationApi';
import type {
  MessageChannelAccount,
  MessageChannelAccountPayload
} from '../../shared/api/notificationApi';
import { usePageRequest } from '../../shared/hooks/usePageRequest';

/** Owns ChannelAccounts queries, editor state and explicit user mutations. */
export function useMessageChannelAccounts(active: boolean) {
  const { message, feedbackError } = usePageFeedback();
  const [channelAccountForm] = Form.useForm<MessageChannelAccountFilters>();
  const [channelAccountFilters, setChannelAccountFilters] =
    useState<MessageChannelAccountFilters>({});
  const [savingChannelAccount, setSavingChannelAccount] = useState(false);
  const [togglingChannelAccountId, setTogglingChannelAccountId] = useState<
    string | null
  >(null);
  const [channelAccountModalOpen, setChannelAccountModalOpen] = useState(false);
  const [editingChannelAccount, setEditingChannelAccount] =
    useState<MessageChannelAccount | null>(null);
  const channelAccountPagination = usePaginationState();

  const query = useMemo(() => ({
    ...channelAccountPagination.pageQuery, ...channelAccountFilters
  }), [channelAccountPagination.pageQuery, channelAccountFilters]);
  const {
    page: channelAccountPage, loading: loadingChannelAccounts, error: channelAccountListError, reload: loadChannelAccounts
  } = usePageRequest(active, listMessageChannelAccounts, query, '通道账号加载失败', channelAccountPagination.setPage);

  function handleChannelAccountSearch(values: MessageChannelAccountFilters) {
    setChannelAccountFilters(normalizeChannelAccountFilters(values));
    channelAccountPagination.setPage(1);
  }

  function handleChannelAccountReset() {
    channelAccountForm.resetFields();
    setChannelAccountFilters({});
    channelAccountPagination.setPage(1);
  }

  function openCreateChannelAccountModal() {
    setEditingChannelAccount(null);
    setChannelAccountModalOpen(true);
  }

  function openEditChannelAccountModal(account: MessageChannelAccount) {
    setEditingChannelAccount(account);
    setChannelAccountModalOpen(true);
  }

  function closeChannelAccountModal() {
    setChannelAccountModalOpen(false);
    setEditingChannelAccount(null);
  }

  async function handleChannelAccountSubmit(
    payload: MessageChannelAccountPayload
  ) {
    setSavingChannelAccount(true);
    try {
      if (editingChannelAccount) {
        await updateMessageChannelAccount(editingChannelAccount.id, payload);
        message.success('通道账号已更新');
      } else {
        await createMessageChannelAccount(payload);
        message.success('通道账号已新增');
      }
      closeChannelAccountModal();
      await loadChannelAccounts();
    } catch {
      message.error(
        editingChannelAccount ? '通道账号更新失败' : '通道账号新增失败'
      );
      throw new Error('channel-account-save-failed');
    } finally {
      setSavingChannelAccount(false);
    }
  }

  async function handleDisableChannelAccount(account: MessageChannelAccount) {
    setTogglingChannelAccountId(account.id);
    try {
      await disableMessageChannelAccount(account.id);
      message.success('通道账号已停用');
      await loadChannelAccounts();
    } catch {
      message.error('通道账号停用失败');
    } finally {
      setTogglingChannelAccountId(null);
    }
  }

  async function handleEnableChannelAccount(account: MessageChannelAccount) {
    setTogglingChannelAccountId(account.id);
    try {
      await enableMessageChannelAccount(account.id);
      message.success('通道账号已启用');
      await loadChannelAccounts();
    } catch {
      message.error('通道账号启用失败');
    } finally {
      setTogglingChannelAccountId(null);
    }
  }

  return {
    feedbackError,
    channelAccountFilters,
    channelAccountListError,
    channelAccountForm,
    channelAccountPage,
    loadingChannelAccounts,
    savingChannelAccount,
    togglingChannelAccountId,
    channelAccountModalOpen,
    editingChannelAccount,
    channelAccountPagination,
    loadChannelAccounts,
    handleChannelAccountSearch,
    handleChannelAccountReset,
    openCreateChannelAccountModal,
    openEditChannelAccountModal,
    closeChannelAccountModal,
    handleChannelAccountSubmit,
    handleDisableChannelAccount,
    handleEnableChannelAccount
  };
}

function normalizeChannelAccountFilters(
  values: MessageChannelAccountFilters
): MessageChannelAccountFilters {
  const filters: MessageChannelAccountFilters = {};
  if (values.channel) {
    filters.channel = values.channel;
  }
  const keyword = values.keyword?.trim();
  if (keyword) {
    filters.keyword = keyword;
  }
  if (values.status) {
    filters.status = values.status;
  }
  return filters;
}
