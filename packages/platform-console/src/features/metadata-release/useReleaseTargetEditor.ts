import { useEffect, useRef } from 'react';

import { ApiError } from '../../shared/api/httpClient';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';

type Options = {
  open: boolean;
  identity?: string;
  onClose: (refresh: boolean) => void;
};

export function useReleaseTargetEditor({ open, identity, onClose }: Options) {
  const recheck = useRef(false);
  useEffect(() => { recheck.current = false; }, [open, identity]);
  const editor = useEditorInteraction({ open, identity, onClose: () => onClose(recheck.current) });

  function reportFailure(error: unknown, fallback: string) {
    // Neither write has a receipt lookup. Keep the draft and read back only after the user closes it.
    if (error instanceof ApiError && error.code === 'METADATA_RELEASE_TARGET_VERSION_CONFLICT') {
      recheck.current = true;
      editor.setError('目标配置已变更。请关闭弹窗，核对最新凭据后再修改。');
    } else if (!(error instanceof ApiError) || error.kind === 'network' || error.kind === 'server') {
      recheck.current = true;
      const reason = error instanceof ApiError && error.kind === 'network' ? '网络异常' : '服务响应异常';
      editor.setError(reason + '，暂时无法确认保存结果。请关闭弹窗后核对目标环境，避免重复提交。');
    } else editor.setError(error.message || fallback);
  }

  return { ...editor, reportFailure };
}
