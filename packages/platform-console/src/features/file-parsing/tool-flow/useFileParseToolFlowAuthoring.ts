import { useEffect, useRef, useState } from 'react';
import type { FileParseFlowDefinition } from '../../../entities/file-parsing/toolFlowTypes';
import {
  getAuthSessionVersion,
  subscribeAuthSession
} from '../../../shared/api/authSessionStorage';
import { ApiError } from '../../../shared/api/httpClient';

type Action<T> = (
  flow: FileParseFlowDefinition,
  rowVersionNo: string,
  signal: AbortSignal
) => Promise<T>;
type Options<P> = {
  identity: string;
  open?: boolean;
  initialFlow: FileParseFlowDefinition;
  rowVersionNo: string;
  actions: {
    save?: Action<{ rowVersionNo: string }>;
    preview?: Action<P>;
    publish?: Action<unknown>;
  };
};
/** One selected draft owns its CAS and writes. Results are tagged with identity, edit revision, and session. */
export function useFileParseToolFlowAuthoring<P = unknown>(
  options: Options<P>
) {
  const latest = useRef(options);
  latest.current = options;
  const [draft, setDraft] = useState(options.initialFlow),
    [rowVersionNo, setRowVersionNo] = useState(options.rowVersionNo);
  const [dirty, setDirty] = useState(false),
    [pending, setPending] = useState(false),
    [previewResult, setPreview] = useState<P>();
  const [error, setError] = useState<{
    message: string;
    status?: number;
    code?: string;
    details?: unknown;
  }>();
  const epoch = useRef(0),
    revision = useRef(0),
    mounted = useRef(true);
  const active = useRef<{
    controller: AbortController;
    promise: Promise<void>;
  }>();
  function invalidate() {
    epoch.current++;
    active.current?.controller.abort();
    active.current = undefined;
    setPending(false);
    setPreview(undefined);
    setError(undefined);
  }
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      active.current?.controller.abort();
    };
  }, []);
  useEffect(() => {
    invalidate();
    setDraft(latest.current.initialFlow);
    setRowVersionNo(latest.current.rowVersionNo);
    setDirty(false);
    revision.current = 0;
  }, [options.identity, options.open]);
  useEffect(
    () =>
      subscribeAuthSession(() => {
        invalidate();
      }),
    []
  );
  function clearPreview() {
    setPreview(undefined);
    setError(undefined);
  }
  function edit(value: FileParseFlowDefinition) {
    revision.current++;
    setDraft(value);
    setDirty(true);
    clearPreview();
  }
  function execute(kind: 'save' | 'preview' | 'publish'): Promise<void> {
    if (active.current) return active.current.promise;
    const action = latest.current.actions[kind];
    if (!action || latest.current.open === false) return Promise.resolve();
    const identity = options.identity,
      session = getAuthSessionVersion(),
      generation = epoch.current,
      editRevision = revision.current;
    const controller = new AbortController();
    setPending(true);
    if (kind === 'preview') clearPreview();
    else setError(undefined);
    const valid = () =>
      mounted.current &&
      !controller.signal.aborted &&
      latest.current.open !== false &&
      latest.current.identity === identity &&
      epoch.current === generation &&
      getAuthSessionVersion() === session;
    const promise = Promise.resolve()
      .then(() => action(draft, rowVersionNo, controller.signal))
      .then((result) => {
        if (!valid()) return;
        if (kind === 'save') {
          setRowVersionNo((result as { rowVersionNo: string }).rowVersionNo);
          if (revision.current === editRevision) setDirty(false);
        }
        if (kind === 'preview' && revision.current === editRevision)
          setPreview(result as P);
        if (kind === 'publish' && revision.current === editRevision)
          setDirty(false);
      })
      .catch((cause) => {
        if (valid() && revision.current === editRevision)
          setError({
            message: cause instanceof Error ? cause.message : '操作失败',
            ...(cause instanceof ApiError
              ? {
                  status: cause.status,
                  code: cause.code,
                  details: cause.details
                }
              : {})
          });
      })
      .finally(() => {
        if (active.current?.controller === controller) {
          active.current = undefined;
          if (mounted.current) setPending(false);
        }
      });
    active.current = { controller, promise };
    return promise;
  }
  return {
    draft,
    rowVersionNo,
    dirty,
    pending,
    error,
    previewResult,
    clearPreview,
    edit,
    save: () => execute('save'),
    preview: () => execute('preview'),
    publish: () => execute('publish')
  };
}
