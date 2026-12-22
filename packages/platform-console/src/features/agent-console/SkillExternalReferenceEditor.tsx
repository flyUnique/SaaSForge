import { Button, Checkbox, Input, Space, Typography } from 'antd';

type ReferenceBase = { connectionCode: string; required: boolean };
type PromptArgument = { name: string; value: string };

export type SkillExternalReferenceDraft = ReferenceBase & (
  | { type: 'MCP_RESOURCE'; uri: string }
  | { type: 'MCP_RESOURCE_TEMPLATE'; uriTemplate: string; arguments: PromptArgument[] }
  | { type: 'MCP_PROMPT'; name: string; arguments: PromptArgument[] }
);

type SkillExternalReference = ReferenceBase & (
  | { type: 'MCP_RESOURCE'; uri: string }
  | { type: 'MCP_RESOURCE_TEMPLATE'; uriTemplate: string; arguments: Record<string, string> }
  | { type: 'MCP_PROMPT'; name: string; arguments: Record<string, string> }
);

const MAX_REFERENCES = 16;

export function validateSkillExternalReferences(value: SkillExternalReferenceDraft[]): SkillExternalReference[] {
  if (value.length > MAX_REFERENCES) throw new Error('每个 Skill 最多添加 16 个外部引用');
  return value.map((reference) => {
    const connectionCode = reference.connectionCode.trim();
    if (!connectionCode) throw new Error('请填写外部引用的连接编码');
    if (reference.type === 'MCP_RESOURCE') {
      const uri = reference.uri.trim();
      if (!uri) throw new Error('请填写资源 URI');
      return { type: reference.type, connectionCode, uri, required: reference.required };
    }
    const template = reference.type === 'MCP_RESOURCE_TEMPLATE';
    const target = template ? reference.uriTemplate.trim() : reference.name.trim();
    if (!target) throw new Error(template ? '请填写资源 URI 模板' : '请填写 Prompt 名称');
    const names = reference.arguments.map((argument) => argument.name.trim());
    if (names.some((argumentName) => !argumentName)) throw new Error(template ? '请填写模板参数名' : '请填写 Prompt 参数名');
    if (new Set(names).size !== names.length) throw new Error(template ? '模板参数名不能重复' : 'Prompt 参数名不能重复');
    const common = {
      connectionCode,
      arguments: Object.fromEntries(reference.arguments.map((argument, index) => [names[index], argument.value])),
      required: reference.required
    };
    return template
      ? { ...common, type: 'MCP_RESOURCE_TEMPLATE', uriTemplate: target }
      : { ...common, type: 'MCP_PROMPT', name: target };
  });
}

export function SkillExternalReferenceEditor({ value, onChange, disabled = false }: {
  value: SkillExternalReferenceDraft[];
  onChange: (value: SkillExternalReferenceDraft[]) => void;
  disabled?: boolean;
}) {
  function update(index: number, reference: SkillExternalReferenceDraft) {
    onChange(value.map((old, i) => i === index ? reference : old));
  }

  return <Space direction="vertical" size={12} style={{ width: '100%' }}>
    <Typography.Text strong>外部上下文引用</Typography.Text>
    <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
      使用 Skill 时才读取已声明的引用；成功内容保存为加密会话快照，同一会话（含重启恢复）复用，新会话重新读取。每个 Skill 最多 16 个引用，外部文本合计最多 64 KiB。
    </Typography.Paragraph>
    <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
      图片和音频按模型支持的输入类型传递；其他二进制内容保存为附件，不自动解析。每个附件最多 256 KiB，每个 Skill 最多 16 个附件、合计 1 MiB。资源模板按已配置的字符串参数展开，并通过原 MCP 连接读取。
    </Typography.Paragraph>
    <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
      必需来源读取失败将停止本轮。可选来源已获授权但暂时不可用时标记为缺失；权限、作用域、配置或内容格式无效仍会阻止使用。Prompt 内容不提升为系统指令。
    </Typography.Paragraph>
    {value.map((reference, index) => <fieldset key={index} disabled={disabled} style={{ border: '1px solid #d9d9d9', borderRadius: 6, padding: 12 }}>
      <legend>{reference.type === 'MCP_RESOURCE' ? 'MCP 资源' : reference.type === 'MCP_RESOURCE_TEMPLATE' ? 'MCP 资源模板' : 'MCP Prompt'} {index + 1}</legend>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Input aria-label={`${reference.type === 'MCP_RESOURCE' ? '资源连接' : reference.type === 'MCP_RESOURCE_TEMPLATE' ? '模板连接' : 'Prompt 连接'} ${index + 1}`} placeholder="连接编码" value={reference.connectionCode} disabled={disabled}
          onChange={(event) => update(index, { ...reference, connectionCode: event.target.value })} />
        {reference.type === 'MCP_RESOURCE' ? <Input aria-label={`资源 URI ${index + 1}`} placeholder="资源 URI" value={reference.uri} disabled={disabled}
          onChange={(event) => update(index, { ...reference, uri: event.target.value })} /> : <>
          {reference.type === 'MCP_RESOURCE_TEMPLATE'
            ? <Input aria-label={`资源 URI 模板 ${index + 1}`} placeholder="例如 context://guide/{topic}" value={reference.uriTemplate} disabled={disabled} maxLength={2048}
              onChange={(event) => update(index, { ...reference, uriTemplate: event.target.value })} />
            : <Input aria-label={`Prompt 名称 ${index + 1}`} placeholder="Prompt 名称" value={reference.name} disabled={disabled}
              onChange={(event) => update(index, { ...reference, name: event.target.value })} />}
          <Typography.Text type="secondary">{reference.type === 'MCP_RESOURCE_TEMPLATE'
            ? '请填写模板使用的全部变量；参数值保留空格和前导零，发布时校验模板和参数。'
            : '参数值按字符串原样传递；无需参数时保留为空。'}</Typography.Text>
          {reference.arguments.map((argument, argumentIndex) => <Space key={argumentIndex} wrap>
            <Input aria-label={`参数名 ${argumentIndex + 1}`} placeholder="参数名" value={argument.name} disabled={disabled}
              onChange={(event) => update(index, { ...reference, arguments: reference.arguments.map((old, i) => i === argumentIndex ? { ...old, name: event.target.value } : old) })} />
            <Input aria-label={`参数值 ${argumentIndex + 1}`} placeholder="字符串参数值" value={argument.value} disabled={disabled}
              onChange={(event) => update(index, { ...reference, arguments: reference.arguments.map((old, i) => i === argumentIndex ? { ...old, value: event.target.value } : old) })} />
            <Button aria-label={`移除参数 ${argumentIndex + 1}`} disabled={disabled}
              onClick={() => update(index, { ...reference, arguments: reference.arguments.filter((_, i) => i !== argumentIndex) })}>移除参数</Button>
          </Space>)}
          <Button disabled={disabled} onClick={() => update(index, { ...reference, arguments: [...reference.arguments, { name: '', value: '' }] })}>添加字符串参数</Button>
        </>}
        <Space>
          <Checkbox checked={reference.required} disabled={disabled} onChange={(event) => update(index, { ...reference, required: event.target.checked })}>必需</Checkbox>
          <Button disabled={disabled} onClick={() => onChange(value.filter((_, i) => i !== index))}>{reference.type === 'MCP_RESOURCE' ? '移除资源' : reference.type === 'MCP_RESOURCE_TEMPLATE' ? '移除资源模板' : '移除 Prompt'}</Button>
        </Space>
      </Space>
    </fieldset>)}
    <Space wrap>
      <Button disabled={disabled || value.length >= MAX_REFERENCES} onClick={() => onChange([...value, { type: 'MCP_RESOURCE', connectionCode: '', uri: '', required: true }])}>添加 MCP 资源</Button>
      <Button disabled={disabled || value.length >= MAX_REFERENCES} onClick={() => onChange([...value, { type: 'MCP_RESOURCE_TEMPLATE', connectionCode: '', uriTemplate: '', arguments: [], required: true }])}>添加 MCP 资源模板</Button>
      <Button disabled={disabled || value.length >= MAX_REFERENCES} onClick={() => onChange([...value, { type: 'MCP_PROMPT', connectionCode: '', name: '', arguments: [], required: true }])}>添加 MCP Prompt</Button>
      <Typography.Text type="secondary">{value.length} / {MAX_REFERENCES}</Typography.Text>
    </Space>
  </Space>;
}
