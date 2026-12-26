import { useCallback, useEffect, useRef, useState } from 'react';
import { getSandboxOperationResult } from '../../shared/api/sandboxApi';
import { useSandboxResource } from './useSandboxResource';

const terminalStatuses = new Set([
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'UNKNOWN'
]);

/** Poll only the submitted operation; uncertain side effects are never resubmitted. */
export function useSandboxAction(
  sandboxId: string,
  active: boolean,
  canExecute = true
) {
  const [operationId, setOperationId] = useState<string>();
  const [terminalId, setTerminalId] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const [submissionError, setSubmissionError] = useState<string>();
  const lock = useRef(false);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const load = useCallback(
    () => getSandboxOperationResult(sandboxId, operationId!),
    [sandboxId, operationId]
  );
  const resource = useSandboxResource(
    load,
    active && Boolean(operationId) && terminalId !== operationId
  );
  const result =
    resource.data?.operation.operationId === operationId
      ? resource.data
      : undefined;
  useEffect(() => {
    if (result && terminalStatuses.has(result.operation.status))
      setTerminalId(result.operation.operationId);
  }, [result]);
  const busy =
    submitting ||
    Boolean(
      operationId && (!result || !terminalStatuses.has(result.operation.status))
    );
  const reset = useCallback(() => {
    setOperationId(undefined);
    setTerminalId(undefined);
    setSubmissionError(undefined);
  }, []);
  const run = useCallback(
    async (submit: () => Promise<{ operationId: string }>) => {
      if (lock.current || busy || !canExecute) return;
      lock.current = true;
      setSubmitting(true);
      reset();
      try {
        const submitted = await submit();
        if (mounted.current) setOperationId(submitted.operationId);
      } catch (error) {
        if (mounted.current)
          setSubmissionError(
            error instanceof Error
              ? error.message
              : '请求提交失败，请先确认操作记录再重试'
          );
      } finally {
        lock.current = false;
        if (mounted.current) setSubmitting(false);
      }
    },
    [busy, canExecute, reset]
  );
  const notice =
    submissionError ||
    (operationId && resource.error) ||
    (result?.operation.status === 'UNKNOWN'
      ? '结果尚未确认，请查看操作记录并对账，勿重复提交。'
      : result?.operation.status === 'FAILED'
        ? result.operation.safeErrorMessage ||
          result.operation.safeErrorCode ||
          '执行失败，请检查操作记录。'
        : result?.operation.status === 'CANCELLED'
          ? '操作已取消。'
          : undefined);
  return { run, reset, busy, result, operationId, notice };
}
