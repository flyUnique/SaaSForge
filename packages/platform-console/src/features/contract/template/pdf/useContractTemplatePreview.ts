import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  ContractTemplatePreviewJob,
  CreateContractTemplatePreviewJobPayload
} from '../../../../entities/contract/types';
import type { FileAccessUrl } from '../../../../shared/api/fileApi';
import {
  createContractTemplatePreviewJob,
  getContractTemplatePreviewJob
} from '../../../../shared/api/contractApi';
import { createFileAccessUrl } from '../../../../shared/api/fileApi';
import {
  isPreviewJobTerminal,
  previewJobErrorMessage
} from './contractTemplatePreviewModel';

export const CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE = 'CONTRACT_TEMPLATE_PREVIEW';

export type ContractTemplatePreviewState = {
  status: 'idle' | 'submitting' | 'polling' | 'succeeded' | 'failed' | 'expired';
  fingerprint?: string;
  job?: ContractTemplatePreviewJob;
  accessUrl?: FileAccessUrl;
  errorMessage?: string;
};

export type UseContractTemplatePreviewOptions = {
  templateId?: string;
  versionId?: string;
  initialPollIntervalMs?: number;
  maxPollIntervalMs?: number;
};

export type UseContractTemplatePreviewResult = {
  state: ContractTemplatePreviewState;
  refresh: (
    payload: CreateContractTemplatePreviewJobPayload,
    fingerprint: string
  ) => Promise<ContractTemplatePreviewJob | undefined>;
  reset: () => void;
};

const initialState: ContractTemplatePreviewState = {
  status: 'idle'
};

export function useContractTemplatePreview(
  options: UseContractTemplatePreviewOptions
): UseContractTemplatePreviewResult {
  const {
    templateId,
    versionId,
    initialPollIntervalMs = 500,
    maxPollIntervalMs = 2_000
  } = options;
  const [state, setState] = useState<ContractTemplatePreviewState>(initialState);
  const activeRequest = useRef<{ sequence: number; controller: AbortController } | null>(null);
  const sequence = useRef(0);

  const abortActive = useCallback(() => {
    activeRequest.current?.controller.abort();
    activeRequest.current = null;
  }, []);

  useEffect(() => () => abortActive(), [abortActive]);

  const reset = useCallback(() => {
    abortActive();
    sequence.current += 1;
    setState(initialState);
  }, [abortActive]);

  const refresh = useCallback(async (payload: CreateContractTemplatePreviewJobPayload, fingerprint: string) => {
    if (!templateId || !versionId) {
      setState({
        status: 'failed',
        fingerprint,
        errorMessage: '合同模板版本不存在'
      });
      return undefined;
    }

    abortActive();
    const requestSequence = sequence.current + 1;
    sequence.current = requestSequence;
    const controller = new AbortController();
    activeRequest.current = {
      sequence: requestSequence,
      controller
    };

    const isCurrent = () => activeRequest.current?.sequence === requestSequence && !controller.signal.aborted;
    setState({
      status: 'submitting',
      fingerprint
    });

    try {
      const reference = await createContractTemplatePreviewJob(templateId, versionId, payload, controller.signal);
      let pollDelay = initialPollIntervalMs;
      while (isCurrent()) {
        const job = await getContractTemplatePreviewJob(templateId, versionId, reference.jobId, controller.signal);
        if (!isCurrent()) {
          return undefined;
        }

        if (!isPreviewJobTerminal(job)) {
          setState({
            status: 'polling',
            fingerprint,
            job
          });
          await delay(pollDelay, controller.signal);
          pollDelay = Math.min(Math.max(pollDelay * 2, pollDelay + 1), maxPollIntervalMs);
          continue;
        }

        if (job.status === 'SUCCEEDED') {
          const accessUrl = await createPreviewAccessUrl(job, controller.signal);
          if (!isCurrent()) {
            return undefined;
          }
          setState({
            status: 'succeeded',
            fingerprint,
            job,
            accessUrl
          });
          return job;
        }

        setState({
          status: job.status === 'EXPIRED' ? 'expired' : 'failed',
          fingerprint,
          job,
          errorMessage: previewJobErrorMessage(job)
        });
        return job;
      }
    } catch (error) {
      if (controller.signal.aborted || isAbortError(error)) {
        return undefined;
      }
      if (!isCurrent()) {
        return undefined;
      }
      setState({
        status: 'failed',
        fingerprint,
        errorMessage: error instanceof Error ? error.message : '合同预览生成失败'
      });
      throw error;
    }
    return undefined;
  }, [abortActive, initialPollIntervalMs, maxPollIntervalMs, templateId, versionId]);

  return {
    state,
    refresh,
    reset
  };
}

async function createPreviewAccessUrl(
  job: ContractTemplatePreviewJob,
  signal: AbortSignal
): Promise<FileAccessUrl> {
  if (!job.previewId || !job.fileCode) {
    throw new Error('合同预览文件未就绪');
  }
  return createFileAccessUrl(
    job.fileCode,
    {
      action: 'PREVIEW',
      bizType: CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE,
      bizId: job.previewId
    },
    signal
  );
}

function delay(milliseconds: number, signal: AbortSignal): Promise<void> {
  if (signal.aborted) {
    return Promise.reject(abortError());
  }
  return new Promise((resolve, reject) => {
    const timer = window.setTimeout(resolve, milliseconds);
    signal.addEventListener('abort', () => {
      window.clearTimeout(timer);
      reject(abortError());
    }, { once: true });
  });
}

function isAbortError(error: unknown) {
  return error instanceof DOMException && error.name === 'AbortError';
}

function abortError() {
  return new DOMException('合同模板预览请求已取消', 'AbortError');
}
