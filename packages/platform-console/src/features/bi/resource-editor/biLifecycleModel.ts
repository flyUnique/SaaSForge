import type { BiValidationResult, BiVersionStatus } from '../../../entities/bi/commonTypes';

export type BiLifecyclePermissions = {
  canRead: boolean;
  canWrite: boolean;
  canPublish: boolean;
};

export type BiLifecycleActions = {
  onCreateDraft: () => Promise<void>;
  onSaveDraft: () => Promise<void>;
  onValidate: () => Promise<void>;
  onPreview: () => Promise<void>;
  onPublish: () => Promise<void>;
  onEnable: () => Promise<void>;
  onDisable: () => Promise<void>;
  onDiscardDraft: () => Promise<void>;
};

export type BiLifecycleButtonStateInput = {
  status: BiVersionStatus;
  permissions: BiLifecyclePermissions;
  validation?: BiValidationResult;
};

export function lifecycleButtonStates({ status, permissions, validation }: BiLifecycleButtonStateInput) {
  const draft = status === 'DRAFT';
  return {
    fieldsReadonly: !permissions.canWrite || !draft,
    createDraftDisabled: !permissions.canWrite || draft,
    saveDraftDisabled: !permissions.canWrite || !draft,
    validateDisabled: !permissions.canWrite || !draft,
    previewDisabled: !permissions.canWrite || !draft,
    publishDisabled: !permissions.canPublish || !draft || validation?.valid !== true,
    discardDraftDisabled: !permissions.canWrite || !draft,
    enableDisabled: !permissions.canPublish,
    disableDisabled: !permissions.canPublish
  };
}

export function versionStatusLabel(status: BiVersionStatus) {
  switch (status) {
    case 'DRAFT':
      return '草稿';
    case 'PUBLISHED':
      return '已发布';
    case 'ARCHIVED':
      return '已归档';
    case 'WITHDRAWN':
      return '已撤销';
    default:
      return status satisfies never;
  }
}

export function normalizeBiLifecycleError(error: unknown) {
  if (isConflict(error)) {
    return '版本已变化，请重新加载后再操作';
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return 'BI 操作失败，请稍后重试';
}

function isConflict(error: unknown) {
  if (!error || typeof error !== 'object') {
    return false;
  }
  const raw = error as { status?: unknown; code?: unknown };
  return raw.status === 409 || raw.code === 'BI_VERSION_CONFLICT';
}
