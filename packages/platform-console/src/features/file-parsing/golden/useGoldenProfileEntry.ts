import { useCallback } from 'react';
import { getFileParseProfile } from '../../../shared/api/fileParsingApi';
import type { GoldenProfileEntryRequest } from './goldenProfileEntry';
import { resolveGoldenProfileEntry } from './goldenProfileEntry';
import { useGoldenQuery } from './useGoldenQuery';
export function useGoldenProfileEntry(request: GoldenProfileEntryRequest, allowed: boolean, onForbidden?: () => void) {
  const code=request.entry?.profileCode, id=request.entry?.versionId, row=request.entry?.rowVersion, hash=request.entry?.contentHash;
  const load=useCallback(async(signal:AbortSignal)=>{
    if (!code || !id || !row || !hash) return undefined;
    return resolveGoldenProfileEntry(await getFileParseProfile(code,signal),{profileCode:code,versionId:id,rowVersion:row,contentHash:hash});
  },[code,id,row,hash]);
  const query=useGoldenQuery(allowed && request.entry ? JSON.stringify(request.entry) : null,load,onForbidden);
  return {target:query.data,error:request.error ?? (request.entry && !allowed ? '需要配置读取权限核对入口版本。' : query.error),loading:query.loading,requested:Boolean(request.entry || request.error),reload:query.reload};
}
