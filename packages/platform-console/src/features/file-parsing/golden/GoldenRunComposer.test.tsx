import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { emptyGoldenAssertions } from './GoldenAssertionsEditor';
import { GoldenRunComposer } from './GoldenRunComposer';
const hash = 'a'.repeat(64);
const profile = { profileId: '4', profileCode: 'actual', displayName: 'Actual', businessHandlerCode: 'h', status: 'ACTIVE', rowVersionNo: '1', summaryColumns: [] };
const version = { ...profile, profileVersionId: '51', versionNo: 3, status: 'PUBLISHED', rowVersionNo: '1', contentHash: hash, inputPolicy: { allowedContentTypes: ['image/png'], maxBytes: '100', maxPages: 1, maxPixelsPerPage: '100' }, stageConfig: [], outputSchema: {}, qualityPolicy: { minQualityScore: 0 }, reviewPolicy: { required: false }, retentionPolicy: { intermediateDays: 1 } };
const revision = { revisionId: '5', caseId: '6', revisionNo: 1, previousRevisionId: null, source: { sourceRequestId: '11', roots: [] }, sourceDigest: hash, expectedDigest: hash, assertions: emptyGoldenAssertions(), actionAt: 'now' };
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('applies saved draft identities per revision without sharing one target across a batch', async () => {
  const writes: string[] = [];
  vi.stubGlobal('fetch', vi.fn((_url: string, init?: RequestInit) => {
    if (init?.method === 'POST') { writes.push(String(init.body)); return Promise.reject(new Error('stop after boundary capture')); }
    return Promise.resolve(wire([]));
  }));
  const second = { ...revision, revisionId: '15', caseId: '16' };
  const firstTarget = { side: 'CANDIDATE' as const, kind: 'DRAFT_SNAPSHOT' as const, versionId: '51', rowVersion: '9007199254740993124', contentHash: 'b'.repeat(64), templates: [] };
  const secondTarget = { ...firstTarget, versionId: '61', rowVersion: '3', contentHash: 'c'.repeat(64) };
  renderWithDesign(<GoldenRunComposer revisions={[revision, second]} candidateOverrides={{ '5': firstTarget, '15': secondTarget }} canExecute onSubmitted={vi.fn()} onLocked={vi.fn()} onRemove={vi.fn()} />);
  await waitFor(() => expect(screen.getByRole('button', { name: '提交评估' })).toBeEnabled());
  fireEvent.click(screen.getByRole('button', { name: '提交评估' }));
  await screen.findByText(/网络异常/);
  expect(JSON.parse(writes[0]).cases).toEqual([{ revisionId: '5', targets: [firstTarget] }, { revisionId: '15', targets: [secondTarget] }]);
});
it('freezes same exact command/key across ambiguous failure and double-click, then explicitly permits a new evaluation', async () => {
  const writes: string[] = []; let reject: (error: Error) => void = () => undefined;
  vi.stubGlobal('fetch', vi.fn((url: string, init: RequestInit) => {
    if (init.method === 'POST') { writes.push(String(init.body)); return new Promise((_resolve, fail) => { reject = fail; }); }
    return Promise.resolve(wire(url.endsWith('/profiles') ? [profile] : { ...profile, versions: [version] }));
  }));
  renderWithDesign(<GoldenRunComposer revisions={[revision]} canExecute onSubmitted={() => undefined} onLocked={() => undefined} onRemove={() => undefined} />);
  fireEvent.click(await screen.findByRole('button', { name: /候选 Profile Actual/ }));
  fireEvent.click(await screen.findByRole('button', { name: /候选 PUBLISHED 3/ }));
  const submit = screen.getByRole('button', { name: '提交评估' });
  submit.focus();
  const reveal = vi.fn();
  submit.scrollIntoView = reveal;
  fireEvent.click(submit); fireEvent.click(submit);
  await waitFor(() => expect(writes).toHaveLength(1)); reject(new TypeError('network lost'));
  await screen.findByText(/网络异常/);
  await waitFor(() => expect(reveal).toHaveBeenCalledWith({ block: 'center', inline: 'nearest' }));
  expect(submit).toHaveFocus();
  fireEvent.click(screen.getByRole('button', { name: '重试相同评估命令' }));
  await waitFor(() => expect(writes).toHaveLength(2)); expect(writes[1]).toBe(writes[0]);
  expect(JSON.parse(writes[0]).cases[0].targets[0].versionId).toBe('51');
  reject(new TypeError('network lost again')); await screen.findByText(/网络异常/);
  fireEvent.click(screen.getByRole('button', { name: '明确开始新的评估' }));
  expect(screen.getByRole('button', { name: '提交评估' })).toBeEnabled();
});

it('requires a visible target selection again after switching single samples A to B to A', async () => {
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/profiles') ? [profile] : { ...profile, versions: [version] }))));
  const props = { canExecute: true, onSubmitted: vi.fn(), onLocked: vi.fn(), onRemove: vi.fn() };
  const view = renderWithDesign(<GoldenRunComposer {...props} revisions={[revision]} />);
  fireEvent.click(await screen.findByRole('button', { name: /候选 Profile Actual/ }));
  fireEvent.click(await screen.findByRole('button', { name: /候选 PUBLISHED 3/ }));
  expect(screen.getByRole('button', { name: '提交评估' })).toBeEnabled();
  view.rerender(<GoldenRunComposer {...props} revisions={[{ ...revision, revisionId: '15', caseId: '16' }]} />);
  expect(screen.getByRole('button', { name: '提交评估' })).toBeDisabled();
  view.rerender(<GoldenRunComposer {...props} revisions={[revision]} />);
  expect(screen.getByRole('button', { name: '提交评估' })).toBeDisabled();
  expect(screen.queryByRole('button', { name: /候选 PUBLISHED 3/ })).not.toBeInTheDocument();
});
it('applies an entry candidate to every selected revision and preserves it on mode changes',async()=>{
 const initial={side:'CANDIDATE' as const,kind:'PUBLISHED' as const,versionId:'61',rowVersion:'7',contentHash:hash,templates:[]};vi.stubGlobal('fetch',vi.fn(()=>Promise.resolve(wire([]))));
 renderWithDesign(<GoldenRunComposer revisions={[revision,{...revision,revisionId:'15',caseId:'16'}]} defaultCandidate={initial} canExecute onSubmitted={vi.fn()} onLocked={vi.fn()} onRemove={vi.fn()}/>);
 await waitFor(()=>expect(screen.getByRole('button',{name:'提交评估'})).toBeEnabled());expect(screen.getAllByText('已选择候选配置版本')).toHaveLength(2);
 fireEvent.mouseDown(screen.getByRole('combobox',{name:'评估模式'}));fireEvent.click(await screen.findByText('解析对比（两侧可能调用 OCR/AI）'));
 expect(screen.getByRole('button',{name:'提交评估'})).toBeDisabled();await waitFor(()=>expect(screen.getAllByText('已选择候选配置版本')).toHaveLength(2));
});
it('keeps the frozen entry candidate across failed submit and later default changes',async()=>{
 const writes:string[]=[];vi.stubGlobal('fetch',vi.fn((_url:string,init?:RequestInit)=>{if(init?.method==='POST'){writes.push(String(init.body));return Promise.reject(new TypeError('lost'));}return Promise.resolve(wire([]));}));
 const initial={side:'CANDIDATE' as const,kind:'DRAFT_SNAPSHOT' as const,versionId:'61',rowVersion:'7',contentHash:hash,templates:[]};const props={revisions:[revision],canExecute:true,onSubmitted:vi.fn(),onLocked:vi.fn(),onRemove:vi.fn()};const view=renderWithDesign(<GoldenRunComposer {...props} defaultCandidate={initial}/>);
 await waitFor(()=>expect(screen.getByRole('button',{name:'提交评估'})).toBeEnabled());fireEvent.click(screen.getByRole('button',{name:'提交评估'}));await screen.findByText(/网络异常/);
 view.rerender(<GoldenRunComposer {...props} defaultCandidate={{...initial,versionId:'62',rowVersion:'8'}}/>);fireEvent.click(screen.getByRole('button',{name:'重试相同评估命令'}));await waitFor(()=>expect(writes).toHaveLength(2));expect(writes[1]).toBe(writes[0]);expect(JSON.parse(writes[0]).cases[0].targets[0].versionId).toBe('61');
});
it('keeps an explicit manual candidate instead of reapplying the entry default',async()=>{
 const writes:string[]=[];vi.stubGlobal('fetch',vi.fn((url:string,init?:RequestInit)=>{if(init?.method==='POST'){writes.push(String(init.body));return Promise.reject(new TypeError('lost'));}return Promise.resolve(wire(url.endsWith('/profiles')?[profile]:{...profile,versions:[version]}));}));
 const initial={side:'CANDIDATE' as const,kind:'DRAFT_SNAPSHOT' as const,versionId:'61',rowVersion:'7',contentHash:hash,templates:[]};renderWithDesign(<GoldenRunComposer revisions={[revision]} defaultCandidate={initial} canExecute onSubmitted={vi.fn()} onLocked={vi.fn()} onRemove={vi.fn()}/>);
 fireEvent.click(await screen.findByRole('button',{name:/候选 Profile Actual/}));fireEvent.click(await screen.findByRole('button',{name:/候选 PUBLISHED 3/}));await waitFor(()=>expect(screen.getByRole('button',{name:'提交评估'})).toBeEnabled());fireEvent.click(screen.getByRole('button',{name:'提交评估'}));await waitFor(()=>expect(writes).toHaveLength(1));expect(JSON.parse(writes[0]).cases[0].targets[0].versionId).toBe('51');
});

it.each([1,2])('preserves manual candidates for %s revisions through required and optional baseline mode changes',async(count)=>{
 const writes:string[]=[];vi.stubGlobal('fetch',vi.fn((url:string,init?:RequestInit)=>{if(init?.method==='POST'){writes.push(String(init.body));return Promise.reject(new TypeError('lost'));}return Promise.resolve(wire(url.endsWith('/profiles')?[profile]:{...profile,versions:[version]}));}));
 const initial={side:'CANDIDATE' as const,kind:'DRAFT_SNAPSHOT' as const,versionId:'61',rowVersion:'7',contentHash:hash,templates:[]};const selected=[revision,{...revision,revisionId:'15',caseId:'16'}].slice(0,count);
 renderWithDesign(<GoldenRunComposer revisions={selected} defaultCandidate={initial} canExecute onSubmitted={vi.fn()} onLocked={vi.fn()} onRemove={vi.fn()}/>);
 for(const item of selected){const card=screen.getByText(`Golden ${item.revisionId} · v1 · 来源 11`).closest('.ant-card') as HTMLElement;fireEvent.click(await within(card).findByRole('button',{name:/候选 Profile Actual/}));fireEvent.click(await within(card).findByRole('button',{name:/候选 PUBLISHED 3/}));}
 fireEvent.mouseDown(screen.getByRole('combobox',{name:'评估模式'}));fireEvent.click(await screen.findByText('解析对比（两侧可能调用 OCR/AI）'));
 for(const item of selected){const card=screen.getByText(`Golden ${item.revisionId} · v1 · 来源 11`).closest('.ant-card') as HTMLElement;fireEvent.click(await within(card).findByRole('button',{name:/基线 Profile Actual/}));fireEvent.click(await within(card).findByRole('button',{name:/基线 PUBLISHED 3/}));}
 if(count===2){fireEvent.mouseDown(screen.getByRole('combobox',{name:'评估模式'}));fireEvent.click(await screen.findByText('规则回放（不调用外部服务）'));}
 await waitFor(()=>expect(screen.getByRole('button',{name:'提交评估'})).toBeEnabled());fireEvent.click(screen.getByRole('button',{name:'提交评估'}));await waitFor(()=>expect(writes).toHaveLength(1));const cases=JSON.parse(writes[0]).cases;expect(cases).toHaveLength(count);for(const item of cases){expect(item.targets.find((target:{side:string})=>target.side==='CANDIDATE').versionId).toBe('51');if(count===2)expect(item.targets).toHaveLength(1);}
});

it('a rejected retry cannot unfreeze a previously unconfirmed submission', async () => {
  const writes: string[] = [];
  const locked = vi.fn();
  vi.stubGlobal('fetch', vi.fn(async (_url: string, init?: RequestInit) => {
    if (init?.method !== 'POST') return wire([]);
    writes.push(String(init.body));
    if (writes.length === 1) throw new TypeError('network lost');
    return new Response(JSON.stringify({
      success: false, code: 'BAD_REQUEST', message: 'FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID'
    }), { status: 400 });
  }));
  const initial = {
    side: 'CANDIDATE' as const, kind: 'DRAFT_SNAPSHOT' as const, versionId: '51',
    rowVersion: '1', contentHash: hash, templates: []
  };
  renderWithDesign(<GoldenRunComposer revisions={[revision]} canExecute defaultCandidate={initial}
    onSubmitted={() => undefined} onLocked={locked} onRemove={() => undefined} />);
  const submit = screen.getByRole('button', { name: '提交评估' });
  await waitFor(() => expect(submit).toBeEnabled());
  fireEvent.click(submit);
  await screen.findByText(/网络异常/);
  const retry = screen.getByRole('button', { name: '重试相同评估命令' });
  fireEvent.click(retry);
  await screen.findByText(/FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID/);
  expect(locked).toHaveBeenCalledTimes(1);
  expect(locked).toHaveBeenCalledWith(true);
  expect(writes).toHaveLength(2);
  expect(writes[1]).toBe(writes[0]);
  expect(retry).toBeEnabled();
  fireEvent.click(screen.getByRole('button', { name: '明确开始新的评估' }));
  expect(locked).toHaveBeenLastCalledWith(false);
  expect(screen.queryByText(/FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID/)).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '提交评估' })).toBeEnabled();
});
