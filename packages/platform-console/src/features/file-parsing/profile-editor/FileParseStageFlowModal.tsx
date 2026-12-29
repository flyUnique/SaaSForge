import { Alert, Button, Modal, Space, Typography } from 'antd';
import { forwardRef, useId, useImperativeHandle, useRef, useState } from 'react';
import type { FileParseFlowDefinition } from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseStageCode } from '../../../entities/file-parsing/types';
import { captureOverlayOpener } from '../../../shared/hooks/useOverlayFocusRestore';
import { createFlowNode, flattenFlowNodes, validateFlowModel } from '../tool-flow/fileParseToolFlowModel';
import { FileParseStageFlowAuthoring, type FileParseFlowAuthoringContext } from '../tool-flow/FileParseStageFlowAuthoring';
import type { FileParseToolFlowEditorHandle } from '../tool-flow/FileParseToolFlowEditor';
import { stageLabel } from './fileParseProfileEditorOptions';

export const FileParseStageFlowModal = forwardRef<FileParseToolFlowEditorHandle, {
  stageCode: FileParseStageCode; value?: FileParseFlowDefinition; onChange: (flow: FileParseFlowDefinition) => void;
  onEdit?: () => void; disabled: boolean; context?: FileParseFlowAuthoringContext; onInvalid: () => void;
}>(function FileParseStageFlowModal({ stageCode, value, onChange, onEdit, disabled, context, onInvalid }, ref) {
  const empty = useRef<FileParseFlowDefinition>({ schemaVersion: 'file-parse-tool-flow/v1', body: createFlowNode('SEQUENCE', 'root') });
  const flow = value ?? empty.current;
  const editor = useRef<FileParseToolFlowEditorHandle>(null);
  const returnToStage = useRef<ReturnType<typeof captureOverlayOpener>>();
  const [open, setOpen] = useState(false);
  const [error, setError] = useState<string>();
  const titleId = useId();
  const focusOnReopen = useRef(false);
  function validate() {
    try {
      const result = editor.current?.validate() ?? validateFlowModel(flow);
      setError(undefined);
      return result;
    } catch (failure) {
      setError(editor.current ? undefined : failure instanceof Error ? failure.message : 'Flow 编排存在未完成的输入');
      focusOnReopen.current = !open;
      setOpen(true);
      onInvalid();
      throw failure;
    }
  }
  useImperativeHandle(ref, () => ({ validate }));
  return <>
    <div className="file-parse-profile-flow-summary">
      <div><Typography.Text strong>阶段 Flow</Typography.Text><br /><Typography.Text type="secondary">{flattenFlowNodes(flow).length} 个节点 · 在独立弹框中编排</Typography.Text></div>
      <Button disabled={false} aria-label={`${disabled ? '查看' : '编排'}${stageLabel(stageCode)} Flow`} onClick={(event) => {
        focusOnReopen.current = false;
        returnToStage.current = captureOverlayOpener(event.currentTarget);
        setOpen(true);
      }}>{disabled ? '查看 Flow' : '编排 Flow'}</Button>
    </div>
    <Modal className="file-parse-profile-flow-modal" title={<span id={titleId}>Flow 编排 · {stageLabel(stageCode)}<Typography.Text type="secondary" style={{display:'block',fontWeight:400,fontSize:12}}>返回后请保存配置草稿</Typography.Text></span>} aria-labelledby={titleId} open={open} width="min(1460px, calc(100vw - 24px))"
      afterOpenChange={visible => {
        if (!visible || !focusOnReopen.current) return;
        focusOnReopen.current = false;
        // An outer save can validate a hidden editor. Wait for the modal's initial focus,
        // and leave alone any control the user has already selected during the transition.
        const active = document.activeElement;
        if (active?.contains(document.getElementById(titleId))) editor.current?.focusFirstProblem?.();
      }}
      afterClose={() => {
        returnToStage.current?.();
        returnToStage.current = undefined;
      }}
      style={{ top: 24 }} destroyOnHidden={false} maskClosable onCancel={() => setOpen(false)} styles={{ body: { height: 'min(760px, calc(100dvh - 190px))', overflow: 'hidden', minWidth: 0, display: 'flex', flexDirection: 'column', gap: 8 } }}
      footer={<Space wrap><Button disabled={false} onClick={() => setOpen(false)}>返回配置</Button>{!disabled && <Button type="primary" onClick={() => { try { validate(); setOpen(false); } catch { /* Error remains in this modal. */ } }}>完成编排</Button>}</Space>}>
      {error && <Alert type="error" showIcon message={error} />}
      <div style={{flex:1,minHeight:0,minWidth:0}}>
        <FileParseStageFlowAuthoring ref={editor} stageCode={stageCode} value={flow} onChange={onChange} onEdit={onEdit} disabled={disabled} context={context} />
      </div>
    </Modal>
  </>;
});
