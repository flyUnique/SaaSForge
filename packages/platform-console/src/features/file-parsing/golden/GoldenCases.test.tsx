import {
  cleanup,
  fireEvent,
  screen,
  waitFor,
  within
} from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenCases } from './GoldenCases';
const hash = 'a'.repeat(64);
const item = {
  caseId: '6',
  code: 'sample',
  description: 'original',
  tags: [],
  currentRevisionId: '5',
  archived: false,
  versionNo: '2',
  createdAt: 'now',
  updatedAt: 'now'
};
const assertions = {
  ignoredPaths: [],
  decimalTolerances: {},
  arrayKeys: {},
  requiredPaths: [],
  absentPaths: [],
  canonicalDatePaths: [],
  expectedErrorCode: null,
  maximumDifferences: 100,
  expectedPageCount: null,
  expectedCandidateCount: null
};
const revision = {
  revisionId: '5',
  caseId: '6',
  revisionNo: 1,
  previousRevisionId: null,
  source: {
    sourceRequestId: '11',
    roots: [
      {
        rootCode: 'actual',
        groupId: '13',
        pageArtifactIds: ['21'],
        replayArtifactIds: ['31']
      }
    ]
  },
  sourceDigest: hash,
  expectedDigest: hash,
  assertions,
  actionAt: 'now'
};
const wire = (data: unknown) =>
  new Response(JSON.stringify({ success: true, data }));
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
it('retains edited metadata after CAS conflict and reloads current version without discarding draft', async () => {
  let version = '2';
  const bodies: string[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init: RequestInit) => {
      if (init.method === 'PUT') {
        bodies.push(String(init.body));
        version = '3';
        return Promise.resolve(
          new Response(
            '{"success":false,"code":"DEBUG_CASE_VERSION_CONFLICT","message":"case changed"}',
            { status: 409 }
          )
        );
      }
      return Promise.resolve(
        wire(
          url.endsWith('/revisions')
            ? []
            : url.includes('?')
              ? [item]
              : { ...item, versionNo: version }
        )
      );
    })
  );
  renderWithDesign(
    <GoldenCases canRead canManage onSelectRevision={() => undefined} />
  );
  fireEvent.click(
    await screen.findByRole('button', { name: '查看样本 sample' })
  );
  fireEvent.click(await screen.findByRole('button', { name: '编辑样本' }));
  const description = await screen.findByLabelText('样本说明');
  fireEvent.change(description, { target: { value: 'my draft' } });
  fireEvent.click(screen.getByRole('button', { name: '保存样本' }));
  expect(await screen.findByText(/case changed/)).toBeInTheDocument();
  expect(description).toHaveValue('my draft');
  fireEvent.click(screen.getByRole('button', { name: '刷新样本版本' }));
  await screen.findByText('当前数据版本 3');
  fireEvent.click(screen.getByRole('button', { name: '保存样本' }));
  await waitFor(() => expect(bodies).toHaveLength(2));
  expect(bodies[1]).toContain('"expectedVersion":"3"');
  expect(bodies[1]).toContain('my draft');
});
it('uses actual lifecycle CAS for retirement then refreshes case and lifecycle; expected read stays precise', async () => {
  let retired = false;
  const calls: { url: string; body?: BodyInit | null }[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init: RequestInit) => {
      calls.push({ url, body: init.body });
      if (url.endsWith('/retire')) {
        retired = true;
        return Promise.resolve(wire(true));
      }
      if (url.endsWith('/expected'))
        return Promise.resolve(
          new Response('{"success":true,"data":{"amount":9007199254740993.01}}')
        );
      if (url.endsWith('/lifecycle'))
        return Promise.resolve(
          wire({
            revisionId: '5',
            caseId: '6',
            isRetired: retired,
            retiredAt: retired ? 'now' : null,
            caseVersion: retired ? '10' : '9',
            caseArchived: false,
            currentRevisionId: '7',
            isCurrent: false
          })
        );
      return Promise.resolve(
        wire(
          url.endsWith('/revisions')
            ? [revision]
            : url.includes('?')
              ? [item]
              : { ...item, currentRevisionId: '7', versionNo: retired ? '10' : '9' }
        )
      );
    })
  );
  renderWithDesign(
    <GoldenCases canRead canManage onSelectRevision={() => undefined} />
  );
  fireEvent.click(
    await screen.findByRole('button', { name: '查看样本 sample' })
  );
  fireEvent.click(
    await screen.findByRole('button', { name: '查看样本版本 1' })
  );
  await screen.findByRole('dialog', { name: '样本版本 v1' });
  await waitFor(() =>
    expect(calls.some((call) => call.url.endsWith('/expected'))).toBe(true)
  );
  expect(
    await screen.findByText('{"amount":9007199254740993.01}')
  ).toBeInTheDocument();
  fireEvent.click(await screen.findByRole('button', { name: '退役版本' }));
  const popover = await screen.findByRole('tooltip');
  fireEvent.click(within(popover).getByRole('button', { name: '确认退役' }));
  await screen.findByText(/^已退役/);
  expect(calls.find((call) => call.url.endsWith('/retire'))?.body).toBe(
    '{"expectedVersion":"9"}'
  );
  expect(
    calls.filter((call) => call.url.endsWith('/lifecycle')).length
  ).toBeGreaterThan(1);
});
it('admits manage-only creation but does not issue result reads; short pages still offer next offset', async () => {
  const fetcher = vi.fn<[string], Promise<Response>>(() =>
    Promise.resolve(wire([]))
  );
  vi.stubGlobal('fetch', fetcher);
  const { unmount } = renderWithDesign(
    <GoldenCases canRead={false} canManage onSelectRevision={() => undefined} />
  );
  expect(screen.getByRole('button', { name: '新建样本' })).toBeInTheDocument();
  expect(fetcher).not.toHaveBeenCalled();
  unmount();
  renderWithDesign(
    <GoldenCases canRead canManage={false} onSelectRevision={() => undefined} />
  );
  await screen.findByText('本页暂无可见样本');
  fireEvent.click(screen.getByRole('button', { name: '下一页样本' }));
  await waitFor(() =>
    expect(
      fetcher.mock.calls.some((call) => String(call[0]).includes('offset=20'))
    ).toBe(true)
  );
  expect(
    screen.queryByRole('button', { name: '新建样本' })
  ).not.toBeInTheDocument();
});

it('uses the platform table and a separate create dialog with discard confirmation', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(wire([item])))
  );
  renderWithDesign(
    <GoldenCases canRead canManage onSelectRevision={vi.fn()} />
  );
  expect(
    await screen.findByRole('columnheader', { name: '样本编码' })
  ).toBeVisible();
  expect(screen.getByRole('columnheader', { name: '更新时间' })).toBeVisible();
  const opener = screen.getByRole('button', { name: '新建样本' });
  opener.focus();
  fireEvent.click(opener);
  const modal = await screen.findByRole('dialog', { name: '新建样本' });
  fireEvent.change(within(modal).getByLabelText('样本编码'), {
    target: { value: 'keep-draft' }
  });
  fireEvent.click(within(modal).getByRole('button', { name: '取消' }));
  fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  await waitFor(() =>
    expect(
      screen.queryByRole('button', { name: '继续编辑' })
    ).not.toBeInTheDocument()
  );
  expect(within(modal).getByLabelText('样本编码')).toHaveValue('keep-draft');
  fireEvent.click(within(modal).getByRole('button', { name: '取消' }));
  fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
  await waitFor(() =>
    expect(
      screen.queryByRole('dialog', { name: '新建样本' })
    ).not.toBeInTheDocument()
  );
  await waitFor(() => expect(opener).toHaveFocus());
});
it('keeps a rejected create dialog and blocks duplicate submits and close while pending', async () => {
  let finish!: (response: Response) => void;
  const fetcher = vi.fn((_url: string, init: RequestInit) =>
    init.method === 'POST'
      ? new Promise<Response>((resolve) => {
          finish = resolve;
        })
      : Promise.resolve(wire([]))
  );
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(
    <GoldenCases canRead={false} canManage onSelectRevision={vi.fn()} />
  );
  fireEvent.click(screen.getByRole('button', { name: '新建样本' }));
  const modal = screen.getByRole('dialog', { name: '新建样本' });
  fireEvent.change(within(modal).getByLabelText('样本编码'), {
    target: { value: 'pending' }
  });
  const submit = within(modal).getByRole('button', { name: '创建样本' });
  fireEvent.click(submit);
  fireEvent.click(submit);
  await waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
  expect(within(modal).getByRole('button', { name: '取消' })).toBeDisabled();
  finish(
    new Response('{"success":false,"message":"create rejected"}', {
      status: 503
    })
  );
  expect(await screen.findByText(/create rejected/)).toBeVisible();
  expect(within(modal).getByLabelText('样本编码')).toHaveValue('pending');
});

it('confirms creation outside the sample list and opens the saved sample', async () => {
  vi.stubGlobal('fetch', vi.fn((url: string, init?: RequestInit) => {
    if (init?.method === 'POST') return Promise.resolve(wire(item));
    if (url.endsWith('/cases/6')) return Promise.resolve(wire(item));
    return Promise.resolve(wire([item]));
  }));
  const { container } = renderWithDesign(
    <GoldenCases canRead canManage onSelectRevision={vi.fn()} />
  );
  await screen.findByText(item.code);
  fireEvent.click(screen.getByRole('button', { name: '新建样本' }));
  const modal = screen.getByRole('dialog', { name: '新建样本' });
  fireEvent.change(within(modal).getByLabelText('样本编码'), {
    target: { value: item.code }
  });
  fireEvent.click(within(modal).getByRole('button', { name: '创建样本' }));

  expect(await screen.findByText('已创建样本 sample')).toBeVisible();
  expect(within(container).queryByText('已创建样本 sample')).not.toBeInTheDocument();
  expect(await screen.findByRole('dialog', { name: /样本详情/ })).toBeVisible();
});
