import type { AiExecutionMode } from './types';

export const executionModeLabels: Record<AiExecutionMode, string> = { SYNC: '同步', ASYNC: '异步' };
export const executionModeOptions = Object.entries(executionModeLabels).map(([value, label]) => ({ value, label }));
