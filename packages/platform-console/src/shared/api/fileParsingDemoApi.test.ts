import { afterEach, expect, it, vi } from 'vitest';
import { getFileParseDemoReference, getFileParseDemoReferenceFile } from './fileParsingApi';
const assertions={ignoredPaths:[],decimalTolerances:{},arrayKeys:{},requiredPaths:[],absentPaths:[],canonicalDatePaths:[],expectedErrorCode:null,maximumDifferences:100,expectedPageCount:2,expectedCandidateCount:1};
const reference={profileCode:'demo-batch-document',profileVersionNo:4,sampleFilename:'reference.zip',sampleContentType:'application/zip',sampleSizeBytes:441,sampleChecksumSha256:'a'.repeat(64),description:'reference',instructions:['Use actual source'],expected:null,assertions};
afterEach(()=>{vi.unstubAllGlobals();});
it('reads a typed reference with exact expected JSON source through an abortable GET',async()=>{
 const fetcher=vi.fn().mockResolvedValue(new Response(JSON.stringify({success:true,data:reference}).replace('"expected":null','"expected":{"amount":9007199254740993.01}')));vi.stubGlobal('fetch',fetcher);
 const controller=new AbortController();const value=await getFileParseDemoReference(controller.signal);expect(value.expected).toBe('{"amount":9007199254740993.01}');expect(value.assertions.expectedPageCount).toBe(2);expect(fetcher.mock.calls[0][0]).toContain('/file-parsing/debug/demo-profile/reference');expect(fetcher.mock.calls[0][1].signal).toBe(controller.signal);expect(fetcher.mock.calls[0][1].body).toBeUndefined();
});
it('rejects malformed reference metadata rather than applying a partial expectation',async()=>{
 vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(JSON.stringify({success:true,data:{...reference,sampleChecksumSha256:'bad'}}))));await expect(getFileParseDemoReference()).rejects.toThrow();
});
it('downloads the authorized attachment without a profile publish, upload or evaluation POST',async()=>{
 const fetcher=vi.fn().mockResolvedValue(new Response('PK-reference',{headers:{'Content-Type':'application/zip','Content-Disposition':'attachment; filename="reference.zip"'}}));vi.stubGlobal('fetch',fetcher);
 const response=await getFileParseDemoReferenceFile();expect(response.filename).toBe('reference.zip');expect(response.blob.size).toBe(12);expect(fetcher).toHaveBeenCalledOnce();expect(fetcher.mock.calls[0][0]).toContain('/file-parsing/debug/demo-profile/reference/file');expect(fetcher.mock.calls[0][1].body).toBeUndefined();
});
