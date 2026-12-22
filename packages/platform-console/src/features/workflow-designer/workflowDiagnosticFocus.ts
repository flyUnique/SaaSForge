/** Focus a server field path using observed DOM attributes, never a user-built CSS selector. */
export function focusWorkflowDiagnosticField(
  root: HTMLElement,
  field: string | undefined
): boolean {
  if (!field) return false;
  const normalized = field
    .replace(/^config\./, '')
    .replace(/^\/config\//, '')
    .replace(/\//g, '.');
  const candidates = [...root.querySelectorAll<HTMLElement>('[data-workflow-field]')];
  const candidate = candidates
    .filter((element) => {
      const path = element.dataset.workflowField;
      return (
        path &&
        (normalized === path ||
          normalized.startsWith(`${path}.`) ||
          normalized.startsWith(`${path}[`))
      );
    })
    .sort(
      (left, right) =>
        (right.dataset.workflowField?.length ?? 0) - (left.dataset.workflowField?.length ?? 0)
    )[0];
  if (!candidate) return false;
  let parent: HTMLElement | null = candidate;
  while (parent && parent !== root) {
    if (parent.tagName === 'DETAILS') (parent as HTMLDetailsElement).open = true;
    if (parent.hasAttribute('data-saasforge-property-section')) {
      const view = parent.ownerDocument.defaultView!;
      parent.dispatchEvent(new view.CustomEvent('saasforge:expand-property-section'));
    }
    parent = parent.parentElement;
  }
  root
    .querySelectorAll('.workflow-field-focus')
    .forEach((element) => element.classList.remove('workflow-field-focus'));
  candidate.classList.add('workflow-field-focus');
  candidate.scrollIntoView?.({ block: 'nearest' });
  const controls = ':is(input,textarea,select,button,[role="combobox"][tabindex])' +
    ':not([type="hidden"]):not(:disabled):not([aria-disabled="true"]):not([hidden])';
  const input = candidate.matches(controls)
    ? candidate
    : candidate.querySelector<HTMLElement>(`${controls}[aria-invalid="true"]`) ??
      candidate.querySelector<HTMLElement>(`${controls}[data-workflow-value], [data-workflow-value] ${controls}`) ??
      candidate.querySelector<HTMLElement>(controls);
  if (!input) candidate.tabIndex = -1;
  const target = input ?? candidate;
  target.focus({ preventScroll: true });
  // Focusing an inactive iframe can activate only the frame. Let the inspector retry on its next paint.
  return target.contains(target.ownerDocument.activeElement);
}

export const workflowInspectorFieldPaths: Record<string, string> = {
  '审批用户 ID': 'assigneePolicy.userIds',
  所需通过数: 'policy.requiredApprovals',
  期限方式: 'deadline.mode',
  审批期限: 'deadline.seconds',
  截止时间: 'deadline.at',
  信号类型: 'wait.signalType',
  恢复时间: 'wait.until',
  最大节点执行数: 'maxNodeExecutions',
  最长循环时间: 'maxElapsedTimeSeconds',
  输出方式: 'end.mode',
  节点名称: 'nodeName',
  执行主体: 'ownerType',
  必须执行: 'required',
  能力编码: 'capabilityCode',
  工具能力: 'capabilityCode',
  能力版本: 'capabilityVersion',
  固定参数: 'arguments',
  输入引用映射: 'argumentRefs',
  '输入映射 JSON': 'inputMapping',
  审批模式: 'policy.mode',
  同意人数: 'policy.quorum',
  指派方式: 'assigneePolicy.type',
  指派编码: 'assigneePolicy.code',
  条件策略: 'conditionKey',
  最大迭代次数: 'maxIterations',
  汇聚模式: 'joinMode',
  最少到达数: 'requiredArrivals',
  等待方式: 'wait.mode',
  信号名称: 'signalName',
  信号来源: 'sourceType',
  'Agent 定义': 'agentDefinitionId',
  'Agent 发布版本': 'agentReleaseId',
  会话策略: 'threadStrategy',
  '连续会话 ID': 'threadId',
  执行指令: 'instruction',
  沙箱模板: 'sandboxTemplateRef',
  沙箱配置: 'sandboxProfileRef',
  '节点配置 JSON': 'config',
  '动作结构 JSON': 'actionSchema',
  '扩展数据 JSON': 'extension'
};
