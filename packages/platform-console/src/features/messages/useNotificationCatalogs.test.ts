import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useNotificationCatalogs } from './useNotificationCatalogs';

const api = vi.hoisted(() => ({
  listMessageTemplates: vi.fn(),
  listRecipientLookups: vi.fn(),
  listRecipientStrategies: vi.fn(),
  listTriggerDefinitions: vi.fn()
}));

vi.mock('../../shared/api/notificationApi', () => api);

function choice(id: string, templateCode: string, channel: string) {
  return { id, templateCode, templateName: id, channels: [channel] };
}

describe('useNotificationCatalogs', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    api.listTriggerDefinitions.mockResolvedValue([]);
    api.listRecipientLookups.mockResolvedValue([]);
    api.listRecipientStrategies.mockResolvedValue([]);
    api.listMessageTemplates.mockResolvedValue({ items: [], hasNext: false });
  });

  it('combines channels without hiding the working owner or repeating a completed page', async () => {
    api.listMessageTemplates
      .mockResolvedValueOnce({ items: [choice('1', 'shared', 'INBOX')], hasNext: true })
      .mockRejectedValueOnce(new Error('Unavailable'))
      .mockResolvedValueOnce({ items: [choice('2', 'shared', 'EMAIL')], hasNext: false })
      .mockResolvedValueOnce({ items: [choice('3', 'another', 'INBOX'), choice('1', 'shared', 'INBOX')], hasNext: false });
    const { result } = renderHook(() => useNotificationCatalogs({ triggers: false, scope: 'TENANT' }));
    const pages = () => result.current.compositionCatalog.templates;
    await waitFor(() => expect(pages()?.retry).toBeDefined());
    expect(result.current.publishedTemplateOptions).toEqual([
      { label: '1 (shared)', value: 'shared', channels: ['INBOX'] }
    ]);
    act(() => { pages()?.retry?.(); pages()?.retry?.(); });
    await waitFor(() => expect(pages()?.retry).toBeUndefined());
    expect(pages()?.loadMore).toBeDefined();
    act(() => { pages()?.loadMore?.(); pages()?.loadMore?.(); });
    await waitFor(() => expect(pages()?.loadMore).toBeUndefined());
    expect(result.current.publishedTemplateOptions).toEqual([
      { label: '2 (shared)', value: 'shared', channels: ['INBOX', 'EMAIL'] },
      { label: '3 (another)', value: 'another', channels: ['INBOX'] }
    ]);
    expect(api.listMessageTemplates.mock.calls.map(([query]) => [query.ownerScope, query.pageNo, query.status])).toEqual([
      ['APP', 1, 'PUBLISHED'], ['TENANT', 1, 'PUBLISHED'], ['TENANT', 1, 'PUBLISHED'], ['APP', 2, 'PUBLISHED']
    ]);
    expect(api.listRecipientLookups).toHaveBeenCalledOnce();
    expect(api.listRecipientStrategies).toHaveBeenCalledOnce();
    expect(api.listTriggerDefinitions).not.toHaveBeenCalled();
  });

  it('cancels the prior owner, ignores late data and drops choices when the editor closes', async () => {
    let finishTenant!: (page: unknown) => void;
    api.listMessageTemplates
      .mockResolvedValueOnce({ items: [choice('1', 'earlier', 'INBOX')], hasNext: false })
      .mockReturnValueOnce(new Promise(resolve => { finishTenant = resolve; }))
      .mockResolvedValueOnce({ items: [choice('2', 'current', 'INBOX')], hasNext: false });
    const { result, rerender } = renderHook(
      ({ scope }: { scope?: 'APP' | 'TENANT' }) => useNotificationCatalogs({ triggers: Boolean(scope), scope }),
      { initialProps: { scope: 'TENANT' } }
    );
    await waitFor(() => expect(result.current.publishedTemplateOptions[0]?.value).toBe('earlier'));
    const tenant = api.listMessageTemplates.mock.calls[1][1] as AbortSignal;
    expect(tenant.aborted).toBe(false);
    rerender({ scope: 'APP' });
    expect(tenant.aborted).toBe(true);
    expect(result.current.publishedTemplateOptions).toEqual([]);
    await waitFor(() => expect(result.current.publishedTemplateOptions[0]?.value).toBe('current'));
    await act(async () => finishTenant({ items: [choice('3', 'late', 'INBOX')], hasNext: true }));
    expect(result.current.publishedTemplateOptions.map(item => item.value)).toEqual(['current']);
    expect(result.current.compositionCatalog.templates?.loadMore).toBeUndefined();
    rerender({});
    expect(result.current.publishedTemplateOptions).toEqual([]);
    expect(api.listMessageTemplates).toHaveBeenCalledTimes(3);
    expect(api.listRecipientStrategies).toHaveBeenCalledOnce();
    expect(api.listTriggerDefinitions).toHaveBeenCalledOnce();
  });

  it('aborts each pending read when unmounted', () => {
    for (const request of Object.values(api)) request.mockReturnValueOnce(new Promise(() => {}));
    const { unmount } = renderHook(() => useNotificationCatalogs({ triggers: true, scope: 'APP' }));
    unmount();
    for (const request of Object.values(api)) {
      expect(request).toHaveBeenCalledOnce();
      expect(request.mock.calls[0][1].aborted).toBe(true);
    }
  });
});
