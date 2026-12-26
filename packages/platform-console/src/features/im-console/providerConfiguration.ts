export type ProviderConfigurationIssue = { field: string; message: string };

export function providerConfigurationIssue(
  provider: string, settings: Record<string, string>, groups: string[]
): ProviderConfigurationIssue | undefined {
  if (provider === 'dingtalk' && settings.card_template_id && !/^[!-~]{1,128}$/.test(settings.card_template_id)) {
    return { field: 'card_template_id', message: '钉钉 AI 卡片模板 ID 仅支持 1 至 128 个非空格可见 ASCII 字符' };
  }
  if (groups.length > 100 || groups.some(group => group.length > 256)) {
    return { field: 'allowedGroups', message: '最多填写 100 个群组 ID。单个 ID 最多 256 字符。' };
  }
  if (provider === 'mattermost' && !groups.length) {
    return { field: 'allowedGroups', message: 'Mattermost 出站 Webhook 需要至少一个允许的群组 ID。' };
  }
  if (provider === 'yunzhijia' && (groups.length !== 1 || groups[0] !== settings.chat_id)) {
    return { field: 'allowedGroups', message: '允许的群组 ID 必须只包含上方填写的群聊 ID' };
  }
}
