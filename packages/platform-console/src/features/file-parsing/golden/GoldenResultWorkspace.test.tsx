import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenResultWorkspace } from './GoldenResultWorkspace';
import { fixtureEntry } from '../diagnostics/diagnosticFixtures';
const wire = (literal: string) => new Response('{"success":true,"data":'+literal+'}');
const result = (value: string) => '{"candidate":{"completeness":"PARTIAL_DEBUG","candidates":[{"rootCode":"root","sourceGroupId":null,"sourceRefs":[],"value":'+value+',"evidence":[]}],"issues":[],"transformations":[],"diagnostics":[],"decisions":[],"counts":{"pageCount":1,"candidateCount":1}},"candidateValue":'+value+'}';
const diff = '{"candidateGolden":{"status":"FAIL","truncated":true,"errorCode":null,"differences":[{"path":"/n","reason":"VALUE","expected":9007199254740993124,"actual":9007199254740993123}]}}';
const diagnostics = '{"version":2,"schema":"layout-diagnostics-v2","entries":[],"offset":0,"limit":100,"hasMore":false,"truncated":false,"truncatedRules":[],"contexts":[]}';
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('shows lossless fields independently of unavailable geometry and keeps comparisons in their own view', async () => {
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/output') ? result('{"n":9007199254740993123,"price":123.4500}') : url.endsWith('/diff') ? diff : diagnostics))));
  renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} />);
  expect(await screen.findByRole('button', { name: '选择字段 /n' })).toHaveTextContent('9007199254740993123');
  expect(screen.getByRole('button', { name: '选择字段 /price' })).toHaveTextContent('123.4500');
  expect(screen.getByText('没有可验证的原文定位')).toBeVisible();
  expect(screen.queryByText('9007199254740993124')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('tab', { name: '版本差异' }));
  expect(await screen.findByText('9007199254740993124')).toBeVisible();
  expect(screen.getByText(/差异已截断/)).toBeVisible();
});
it.each(['success', 'forbidden'])('discards old %s output when the run-case identity changes', async late => {
  let finish: (response: Response) => void = () => undefined;
  const forbidden = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string) => url.includes('/cases/8/output') ? new Promise(resolve => { finish = resolve; }) : Promise.resolve(wire(url.endsWith('/output') ? result('{"current":"visible"}') : url.endsWith('/diff') ? diff : diagnostics))));
  const view = renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} onForbidden={forbidden} />);
  view.rerender(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '9', side: 'CANDIDATE' }} onForbidden={forbidden} />);
  await screen.findByRole('button', { name: '选择字段 /current' });
  await act(async () => finish(late === 'success' ? wire(result('{"old":"private"}')) : new Response('{"success":false,"message":"old forbidden"}', { status: 403 })));
  expect(screen.queryByText(/private|old forbidden/)).not.toBeInTheDocument(); expect(forbidden).not.toHaveBeenCalled();
});

it('returns to the document pane when locating a source from the narrow-screen inspector', async () => {
  const entry = { ...fixtureEntry(), state: 'SUCCEEDED', layer: 'VALUE', geometry: { ...fixtureEntry().geometry, artifactId: '20', chain: [] } };
  const evidence = [{ target: '/amount', sourceArtifactId: '20', debugRawFileId: '900', sources: [{ providerPath: entry.providerPath, blockId: entry.blockId }] }];
  const candidate = { rootCode: 'root', sourceGroupId: null, sourceRefs: ['artifact:20'], value: { fields: { amount: '1280.00' }, fieldEvidence: evidence }, evidence };
  const output = { candidate: { completeness: 'PARTIAL_DEBUG', candidates: [candidate], issues: [], transformations: [], diagnostics: [], decisions: [], counts: { pageCount: 1, candidateCount: 1 } }, candidateValue: candidate.value };
  vi.stubGlobal('fetch', vi.fn((url: string) => url.endsWith('/content') ? Promise.resolve(new Response('body unavailable', { status: 503 })) : Promise.resolve(wire(JSON.stringify(url.endsWith('/output') ? output : url.endsWith('/diff') ? JSON.parse(diff) : url.includes('/diagnostics?') ? { version: 2, schema: 'layout-diagnostics-v2', entries: [entry], offset: 0, limit: 100, hasMore: false, truncated: false, truncatedRules: [], contexts: [] } : {})))));
  renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} />);
  await screen.findByRole('button', { name: '选择字段 /fields/amount' });
  fireEvent.click(screen.getByRole('radio', { name: '字段、规则与来源' }));
  fireEvent.click(screen.getByRole('tab', { name: '来源' }));
  fireEvent.click(await screen.findByRole('button', { name: '定位原文' }));
  const documentPane = screen.getByRole('region', { name: '原文与差异' });
  expect(documentPane).toHaveAttribute('data-active', 'true');
  await waitFor(() => expect(documentPane).toHaveFocus());
});

it('locates a difference field and returns to the document without inventing source evidence', async () => {
  const changes = { candidateGolden: { status: 'FAIL', truncated: false, errorCode: null, differences: [{ path: '/b', reason: 'VALUE', expected: 3, actual: 2 }] } };
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/output') ? result('{"a":1,"b":2}') : url.endsWith('/diff') ? JSON.stringify(changes) : diagnostics))));
  renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} />);
  await screen.findByRole('button', { name: '选择字段 /a' });
  fireEvent.click(screen.getByRole('tab', { name: '版本差异' }));
  fireEvent.click(await screen.findByRole('button', { name: '定位差异字段 /b' }));
  expect(screen.getByRole('button', { name: '选择字段 /b' })).toHaveClass('is-selected');
  await waitFor(() => expect(screen.getByRole('button', { name: '选择字段 /b' })).toHaveFocus());
  expect(screen.getByRole('tab', { name: '原文联动' })).toHaveAttribute('aria-selected', 'true');
  expect(screen.getByText('没有可验证的原文定位')).toBeVisible();
});

it('explains a missing difference path beside fields while preserving the selected group, field and source', async () => {
  const entry = fixtureEntry();
  const candidates = [
    { rootCode: 'first', sourceGroupId: null, sourceRefs: [], value: { first: 1 }, evidence: [] },
    { rootCode: 'second', sourceGroupId: null, sourceRefs: [], value: { a: 1, b: 2 }, evidence: [] }
  ];
  const output = { candidate: { completeness: 'PARTIAL_DEBUG', candidates, issues: [], transformations: [], diagnostics: [], decisions: [], counts: { pageCount: 1, candidateCount: 2 } }, candidateValue: candidates.map(candidate => candidate.value) };
  const changes = { schemaVersion: 'file-parse-debug-diff/v2', candidateGolden: { status: 'FAIL', truncated: false, errorCode: null, differences: [{ path: '/1/pages', reason: 'VALUE', expectedKind: 'ARRAY', actualKind: 'MISSING', expected: null, actual: null }] } };
  const diagnosticPage = { version: 2, schema: 'layout-diagnostics-v2', entries: [entry], offset: 0, limit: 100, hasMore: false, truncated: false, truncatedRules: [], contexts: [] };
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(url.endsWith('/content') ? new Response('body unavailable', { status: 503 }) : wire(JSON.stringify(url.endsWith('/output') ? output : url.endsWith('/diff') ? changes : diagnosticPage)))));
  renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} />);
  await screen.findByRole('button', { name: '选择字段 /first' });
  const group = screen.getByRole('combobox', { name: '结果分组' }).closest('.ant-select');
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '结果分组' }));
  fireEvent.click(await screen.findByText('second · 分组 未提供 · 候选 2'));
  const field = await screen.findByRole('button', { name: '选择字段 /b' });
  fireEvent.click(field);
  const sourceLabel = '1. 标题锚点 · /amount · strategy:crop · CONTENT_FAILURE';
  const source = screen.getByRole('combobox', { name: '选择诊断目标' }).closest('.ant-select');
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '选择诊断目标' }));
  fireEvent.click(await screen.findByText(sourceLabel));
  expect(field).toHaveClass('is-selected');
  expect(source).toHaveTextContent(sourceLabel);
  fireEvent.click(screen.getByRole('tab', { name: '版本差异' }));
  fireEvent.click(await screen.findByRole('button', { name: '定位差异字段 /1/pages' }));
  const inspector = screen.getByRole('complementary', { name: '字段规则与来源' });
  expect(within(inspector).getByText('差异路径 /1/pages 在当前结果中不存在，未能定位；当前字段和来源选择保持不变。')).toBeVisible();
  expect(inspector).toHaveAttribute('data-active', 'true');
  await waitFor(() => expect(inspector).toHaveFocus());
  expect(group).toHaveTextContent('second · 分组 未提供 · 候选 2');
  expect(field).toHaveClass('is-selected');
  expect(source).toHaveTextContent(sourceLabel);
  expect(screen.getByRole('tab', { name: '版本差异' })).toHaveAttribute('aria-selected', 'true');
});

it('focuses evidence on the selected rule and expands other fields only explicitly', async () => {
  URL.createObjectURL = vi.fn(() => 'blob:focus'); URL.revokeObjectURL = vi.fn();
  const entry = { ...fixtureEntry(), state: 'SUCCEEDED', layer: 'VALUE', geometry: { ...fixtureEntry().geometry, artifactId: '20', chain: [] } };
  const evidence = [{ target: '/amount', sourceArtifactId: '20', debugRawFileId: '900', sources: [{ providerPath: entry.providerPath, blockId: entry.blockId }] }];
  const candidate = { rootCode: 'root', sourceGroupId: null, sourceRefs: ['artifact:20'], value: { fields: { amount: '1280.00' }, fieldEvidence: evidence }, evidence };
  const output = { candidate: { completeness: 'PARTIAL_DEBUG', candidates: [candidate], issues: [], transformations: [], diagnostics: [], decisions: [], counts: { pageCount: 1, candidateCount: 1 } }, candidateValue: candidate.value };
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(url.endsWith('/content') ? new Response('synthetic', { headers: { 'Content-Type': 'image/png' } }) : wire(JSON.stringify(url.endsWith('/output') ? output : url.endsWith('/diff') ? JSON.parse(diff) : { version: 2, schema: 'layout-diagnostics-v2', entries: [entry, { ...entry, target: '/other', rulePath: '/fields/1', blockId: 'other' }], offset: 0, limit: 100, hasMore: false, truncated: false, truncatedRules: [], contexts: [] })))));
  renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} />);
  const image = await screen.findByAltText('受保护诊断正文');
  Object.defineProperties(image, { naturalWidth: { value: 1000 }, naturalHeight: { value: 800 } }); fireEvent.load(image);
  expect(await screen.findAllByRole('button', { name: /选择证据/ })).toHaveLength(1);
  fireEvent.click(screen.getByRole('button', { name: /图\s*层/ }));
  fireEvent.click(await screen.findByRole('checkbox', { name: '显示本页其他字段证据' }));
  expect(screen.getAllByRole('button', { name: /选择证据/ })).toHaveLength(2);
});

it('limits the selection to this field page and forgets the filter and manual source when paging', async () => {
  const fields = Object.fromEntries(Array.from({ length: 102 }, (_, i) => ['line' + i, i]));
  const output = result(JSON.stringify({ fields }));
  const page = JSON.stringify({ ...JSON.parse(diagnostics), entries: [fixtureEntry()] });
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(url.endsWith('/content')
    ? new Response('body unavailable', { status: 503 })
    : wire(url.endsWith('/output') ? output : url.endsWith('/diff') ? diff : page))));
  renderWithDesign(<GoldenResultWorkspace selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }} />);
  const search = screen.getByLabelText('筛选本页字段');
  await screen.findByLabelText('选择字段 /fields/line98');
  expect(screen.queryByLabelText('选择字段 /fields/line99')).not.toBeInTheDocument();
  expect(screen.getByText('上一页字段').closest('button')).toBeDisabled();
  search.focus();
  fireEvent.compositionStart(search);
  fireEvent.change(search, { target: { value: 'line98' } });
  fireEvent.keyDown(search, { key: 'Enter', isComposing: true });
  expect(search).toHaveFocus();
  fireEvent.keyUp(search, { key: 'Enter' });
  fireEvent.compositionEnd(search);
  fireEvent.keyDown(search, { key: 'Enter' });
  expect(screen.getByLabelText('选择字段 /fields/line98')).toHaveFocus();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '选择诊断目标' }));
  fireEvent.click(await screen.findByText('1. 标题锚点 · /amount · strategy:crop · CONTENT_FAILURE'));
  expect(screen.getByText(/正在手动查看诊断/)).toBeVisible();
  fireEvent.click(screen.getByText('下一页字段'));
  expect(search).toHaveValue('');
  expect(screen.getByLabelText('选择字段 /fields/line99')).toHaveAttribute('aria-pressed', 'true');
  expect(screen.queryByLabelText('选择字段 /fields/line98')).not.toBeInTheDocument();
  expect(screen.getByText('下一页字段').closest('button')).toBeDisabled();
  expect(screen.queryByText(/正在手动查看诊断/)).not.toBeInTheDocument();
  expect(screen.getByText('没有可验证的原文定位')).toBeVisible();
  fireEvent.click(screen.getByText('上一页字段'));
  expect(screen.getByLabelText('选择字段 /fields/line0')).toHaveAttribute('aria-pressed', 'true');
});
