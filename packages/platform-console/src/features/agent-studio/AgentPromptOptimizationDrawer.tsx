import { ExperimentOutlined } from '@ant-design/icons';
import { Alert, Button, Input, Space, Typography } from 'antd';
import { useId, useRef, useState } from 'react';

import { optimizeAgentStudioPrompt } from '../../shared/api/agentApi';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { isAgentAdmissionRejection } from '../agent-console/agentSendConfirmation';
import { createIdempotencyKey } from '../agent-console/createIdempotencyKey';

type Suggestion = {
  goal: string;
  instruction: string;
  invocationId: string;
  original: string;
  text: string;
};

export function useAgentPromptOptimization(definitionId?: string, instruction = '') {
  const [open, setOpen] = useState(false);
  const [goal, setGoal] = useState('提高指令清晰度、边界和可执行性');
  const [suggestion, setSuggestion] = useState<Suggestion>();
  const confirm = useConfirmAction();
  // Scoped to the current Studio session. Never persist the instruction or the goal in browser storage.
  const attempt = useRef<Parameters<typeof optimizeAgentStudioPrompt>[1]>();
  const edited = suggestion !== undefined && suggestion.text !== suggestion.original;
  const missingInstruction = !instruction.trim();
  const missingGoal = !goal.trim();
  const canGenerate = Boolean(definitionId && !missingInstruction && !missingGoal);
  const editor = useEditorInteraction({
    open, identity: definitionId, isDirty: () => edited,
    onClose: close
  });

  function close() {
    setOpen(false);
    setSuggestion(undefined);
    editor.setError(undefined);
  }

  async function mayReplace(clear: boolean, isCurrent: () => boolean) {
    const accepted = !edited || await confirm({
      title: clear ? '清除修改过的建议？' : '重新生成建议？',
      content: clear ? '清除后无法恢复你修改过的内容。' : '生成成功后将替换你修改过的内容。生成失败会保留原文。',
      danger: true, okText: clear ? '确认清除' : '继续生成', cancelText: '继续编辑'
    });
    if (!isCurrent()) return false;
    // Declining the confirmation leaves the previous generation result unchanged.
    if (!accepted) editor.setError(editor.error);
    return accepted;
  }

  function generate() {
    if (!definitionId || !canGenerate) return;
    return editor.submit(async isCurrent => {
      if (!await mayReplace(false, isCurrent)) return;
      const request = attempt.current?.goal === goal && attempt.current.instruction === instruction
        ? attempt.current
        : { instruction, goal, idempotencyKey: createIdempotencyKey('agent-prompt-optimize') };
      attempt.current = request;
      try {
        const { optimizedPrompt, invocationId } = await optimizeAgentStudioPrompt(definitionId, request);
        if (!isCurrent()) return;
        attempt.current = undefined;
        setSuggestion({ instruction, goal, invocationId, original: optimizedPrompt, text: optimizedPrompt });
      } catch (error) {
        if (!isCurrent()) return;
        if (isAgentAdmissionRejection(error)) attempt.current = undefined;
        editor.setError(error instanceof Error && error.message ? error.message : '生成失败，请重试。');
      }
    });
  }

  function clear() {
    return editor.submit(async isCurrent => {
      if (await mayReplace(true, isCurrent)) setSuggestion(undefined);
    });
  }

  return {
    open, show: () => setOpen(true), close: editor.close, pending: editor.pending, dirty: editor.dirty,
    error: editor.error, generate, clear, goal, setGoal, suggestion,
    canGenerate, missingGoal, missingInstruction,
    priorGoal: suggestion && suggestion.goal !== goal,
    priorInstruction: suggestion && suggestion.instruction !== instruction,
    edit: (text: string) => setSuggestion(value => value && { ...value, text }),
    apply(onApply: (text: string) => void) {
      if (editor.isLocked() || !suggestion?.text.trim() || suggestion.goal !== goal || suggestion.instruction !== instruction) return;
      onApply(suggestion.text);
      close();
    }
  };
}

export function AgentPromptOptimizationDrawer({ state, onInspect, onApply, draftPending }: {
  state: ReturnType<typeof useAgentPromptOptimization>;
  onInspect?: (invocationId: string) => void;
  onApply: (text: string) => void;
  draftPending: boolean;
}) {
  const { pending, suggestion, priorGoal, priorInstruction, error } = state;
  const goalHint = useId();
  const previous = priorGoal || priorInstruction || Boolean(error);
  return (
    <DetailDrawer title="AI 指令优化" width={620} open={state.open} closable={!pending}
      keyboard={!pending} maskClosable={!pending} destroyOnHidden onClose={() => void state.close()}>
      <Space direction="vertical" className="agent-studio-full-width">
        <Typography.Text type="secondary">先填写优化目标，再生成建议。建议不会自动覆盖当前草稿。</Typography.Text>
        <Alert type="info" showIcon message="受治理的 AI 调用"
          description="服务端通过 agent-prompt-optimizer 用例选择模型。当前系统指令按 CONFIDENTIAL 分类发送，并记录可调试的 AI 调用。" />
        {state.missingInstruction && <Alert type="warning" showIcon message="请先在草稿中填写系统指令。" />}
        <Input aria-label="指令优化目标" value={state.goal} disabled={pending} aria-required="true"
          aria-invalid={state.missingGoal} aria-describedby={state.missingGoal ? goalHint : undefined}
          onChange={event => state.setGoal(event.target.value)} />
        {state.missingGoal && <Typography.Text id={goalHint} type="danger" role="alert">请填写优化目标。</Typography.Text>}
        <Button type="primary" icon={<ExperimentOutlined aria-hidden="true" />} loading={pending}
          disabled={!state.canGenerate} onClick={() => void state.generate()}>生成优化建议</Button>
        {error && <Alert type="error" showIcon message={error} />}
        {suggestion && <>
          <Alert type={previous ? 'warning' : 'success'} showIcon
            message={previous ? '以下是上一次生成的建议' : '优化建议已生成'}
            description={<Space wrap>
              {priorInstruction && <span>系统指令已变更，请重新生成建议。</span>}
              {priorGoal && <span>优化目标已变更，请重新生成，或恢复原目标后应用。</span>}
              {priorGoal && !priorInstruction && <Button size="small" disabled={pending}
                onClick={() => state.setGoal(suggestion.goal)}>恢复原目标</Button>}
              <Typography.Text type="secondary">调用 ID：{suggestion.invocationId}</Typography.Text>
              {onInspect && <Button type="link" size="small" disabled={pending}
                onClick={() => onInspect(suggestion.invocationId)}>查看调用记录</Button>}
            </Space>} />
          <Input.TextArea aria-label="优化后的指令" value={suggestion.text} disabled={pending}
            onChange={event => state.edit(event.target.value)} autoSize={{ minRows: 8, maxRows: 16 }} />
          <Space wrap>
            <Button disabled={pending} onClick={() => void state.clear()}>清除建议</Button>
            <Button type="primary" disabled={draftPending || pending || priorGoal || priorInstruction || !suggestion.text.trim()}
              onClick={() => state.apply(onApply)}>应用到草稿</Button>
          </Space>
        </>}
      </Space>
    </DetailDrawer>
  );
}
