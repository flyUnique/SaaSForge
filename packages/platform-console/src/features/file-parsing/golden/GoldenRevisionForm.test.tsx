import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenRevisionForm } from './GoldenRevisionForm';
const hash = 'a'.repeat(64);
const root = { requestId: '11', rootUnitId: '12', rootCode: 'native:root', groupId: '13', groupCode: 'actual-group', groupType: 'DOCUMENT', groupOrder: 0, groupState: 'READY', profileId: '14', profileVersionId: '15', profileCode: 'documents', profileVersion: 1, profileContentHash: hash, businessHandlerCode: 'h', unitState: 'SUCCEEDED', generation: '1', attempt: 1, pageCount: 1, availability: 'METADATA_ONLY' };
const item = { caseId: '6', code: 'sample', description: '', tags: [], currentRevisionId: null, archived: false, versionNo: '9007199254740993', createdAt: 'now', updatedAt: 'now' };
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

async function selectGoldenSource() {
  fireEvent.change(screen.getByLabelText('来源请求 ID'), { target: { value: '11' } });
  const loadSource = screen.getByRole('button', { name: '读取来源目录' });
  await act(async () => { fireEvent.click(loadSource); });
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  fireEvent.click(await screen.findByLabelText('页 21'));
  fireEvent.click(screen.getByLabelText('回放 31'));
}

it('blocks invalid raw Golden data, preserves it on error, and writes exact source IDs/numbers with current CAS', async () => {
  const writes: string[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string, init: RequestInit) => {
    if (init.method === 'POST') { writes.push(String(init.body)); return Promise.resolve(new Response('{"success":false,"message":"admission denied"}', { status: 409 })); }
    return Promise.resolve(wire(url.includes('/items') ? { root, mode: 'RULE_REPLAY', pages: [{ artifactId: '21', role: 'INPUT', inputItemId: '22', pageIndex: 0, rootOrder: 0, groupItemOrder: 0, groupItemRole: 'ORIGINAL', contentType: 'image/png', checksumSha256: hash, width: 100, height: 200, selectable: true, availability: 'REQUIRES_ADMISSION' }], nextPageOffset: null, hasMorePages: false, replay: [{ artifactId: '31', role: 'OCR_RAW', pageIndex: 0, contentType: 'application/json', checksumSha256: hash, producerUnitId: '32', producerCode: 'extract', producerState: 'SUCCEEDED', pageArtifactIds: ['21'], coverageTruncated: false, selectable: true, availability: 'REQUIRES_ADMISSION' }], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY' } : { requestId: '11', mode: 'RULE_REPLAY', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }));
  }));
  renderWithDesign(<GoldenRevisionForm item={item} onAppended={() => undefined} onReloadCase={() => undefined} />);
  await selectGoldenSource();
  const raw = screen.getByLabelText('Golden JSON 源码');
  fireEvent.change(raw, { target: { value: '{"amount":9007199254740993.' } });
  expect(screen.getByRole('button', { name: '保存新 Golden 版本' })).toBeDisabled();
  fireEvent.change(raw, { target: { value: '{"amount":9007199254740993.01}' } });
  fireEvent.click(screen.getByRole('button', { name: '保存新 Golden 版本' }));
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(writes[0]).toContain('"expected":{"amount":9007199254740993.01}');
  expect(writes[0]).toContain('"expectedVersion":"9007199254740993"');
  expect(writes[0]).toContain('"sourceRequestId":"11"'); expect(writes[0]).toContain('"rootCode":"native:root"');
  await screen.findByText(/admission denied/);
  expect(raw).toHaveValue('{"amount":9007199254740993.01}');
});

it('applies reference values while retaining an explicitly selected authorized source and the original capture mode', async () => {
  const writes:string[]=[];
  const assertions={ignoredPaths:[],decimalTolerances:{},arrayKeys:{},requiredPaths:[],absentPaths:[],canonicalDatePaths:[],expectedErrorCode:null,maximumDifferences:100,expectedPageCount:2,expectedCandidateCount:1};
  vi.stubGlobal('fetch',vi.fn((url:string,init:RequestInit)=>{
    if(init.method==='POST'){writes.push(String(init.body));return Promise.resolve(new Response('{"success":false,"message":"controlled save failure"}',{status:409}));}
    if(url.endsWith('/demo-profile/reference'))return Promise.resolve(wire({profileCode:'demo-batch-document',profileVersionNo:4,sampleFilename:'reference.zip',sampleContentType:'application/zip',sampleSizeBytes:441,sampleChecksumSha256:hash,description:'reference preset',instructions:[],expected:{text:'authored reference'},assertions}));
    return Promise.resolve(wire(url.includes('/items')?{root,mode:'RULE_REPLAY',pages:[{artifactId:'21',role:'INPUT',inputItemId:'22',pageIndex:0,rootOrder:0,groupItemOrder:0,groupItemRole:'ORIGINAL',contentType:'image/png',checksumSha256:hash,width:100,height:200,selectable:true,availability:'REQUIRES_ADMISSION'}],nextPageOffset:null,hasMorePages:false,replay:[{artifactId:'31',role:'OCR_RAW',pageIndex:0,contentType:'application/json',checksumSha256:hash,producerUnitId:'32',producerCode:'extract',producerState:'SUCCEEDED',pageArtifactIds:['21'],coverageTruncated:false,selectable:true,availability:'REQUIRES_ADMISSION'}],nextReplayAfterId:null,hasMoreReplay:false,requiresAdmission:true,availability:'METADATA_ONLY'}:{requestId:'11',mode:'RULE_REPLAY',entries:[root],nextAfterId:null,hasMore:false,requiresAdmission:true,availability:'METADATA_ONLY'}));
  }));
  renderWithDesign(<GoldenRevisionForm item={item} onAppended={()=>undefined} onReloadCase={()=>undefined}/>);
  await selectGoldenSource();
  fireEvent.click(screen.getByRole('button',{name:'内置示例 Golden 参考'}));await screen.findByText('reference preset');fireEvent.click(screen.getByRole('button',{name:'应用到当前草稿'}));
  expect(writes).toHaveLength(0);expect(screen.getByLabelText('来源请求 ID')).toHaveValue('11');fireEvent.click(screen.getByRole('button',{name:'保存新 Golden 版本'}));await waitFor(()=>expect(writes).toHaveLength(1));
  const command=JSON.parse(writes[0]);expect(command.source).toEqual({sourceRequestId:'11',roots:[{groupId:'13',rootCode:'native:root',pageArtifactIds:['21'],replayArtifactIds:['31']}]});expect(command.captureMode).toBe('RULE_REPLAY');expect(command.expected).toEqual({text:'authored reference'});expect(command.assertions.expectedPageCount).toBe(2);
});
