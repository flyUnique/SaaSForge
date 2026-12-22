import { useCallback, useEffect, useRef, useState } from 'react';
import type { FileParsingToolDebugApi, ToolDebugRun } from '../../../shared/api/fileParsingToolDebugApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { toolDebugError } from './useFileParseToolDebug';

/** Historical reads have their own owner channels and never replace a current execution run. */
export function useToolDebugHistory(api: FileParsingToolDebugApi, canRead: boolean) {
  const epoch = useRequestEpoch();
  const runController = useRef<AbortController>();
  const outputController = useRef<AbortController>();
  const [run, setRun] = useState<ToolDebugRun>();
  const [output, setOutput] = useState<string>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [outputLoading, setOutputLoading] = useState(false);
  useEffect(() => () => { runController.current?.abort(); outputController.current?.abort(); }, []);
  useEffect(() => {
    if (canRead) return;
    epoch.invalidate('history-run'); epoch.invalidate('history-output');
    runController.current?.abort(); outputController.current?.abort();
    setRun(undefined); setOutput(undefined); setError(undefined); setLoading(false); setOutputLoading(false);
  }, [canRead, epoch]);
  const read = useCallback(async (id: string) => {
    if (!canRead) return;
    const current = epoch.begin('history-run'); epoch.invalidate('history-output');
    runController.current?.abort(); outputController.current?.abort();
    const controller = new AbortController(); runController.current = controller;
    setRun(undefined); setOutput(undefined); setError(undefined); setLoading(true); setOutputLoading(false);
    try {
      const value = await api.run(id, controller.signal);
      if (!current()) return;
      if (value.runId !== id) throw new Error('历史运行编号响应不匹配');
      setRun(value);
    } catch (failure) { if (current()) setError(toolDebugError(failure)); }
    finally { if (current()) setLoading(false); }
  }, [api, canRead, epoch]);
  useEffect(() => {
    if (!canRead || !run?.resultAvailable) return;
    const current = epoch.begin('history-output'), controller = new AbortController(); outputController.current = controller;
    setOutputLoading(true);
    void api.output(run.runId, controller.signal).then(value => { if (current()) setOutput(value.literal); })
      .catch(failure => { if (current()) setError(toolDebugError(failure)); })
      .finally(() => { if (current()) setOutputLoading(false); });
    return () => { controller.abort(); epoch.invalidate('history-output'); };
  }, [api, canRead, epoch, run?.runId, run?.resultAvailable]);
  return { run, output, error, loading, outputLoading, read };
}
