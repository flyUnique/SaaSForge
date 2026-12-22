export type ExecutionScope = 'APP' | 'PLATFORM';

export type ExecutionContext =
  | { executionScope: 'APP'; sourceAppId: string }
  | { executionScope: 'PLATFORM'; sourceAppId: null };
