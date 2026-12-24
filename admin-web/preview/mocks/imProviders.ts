import type {
  ImProvider,
  ImProviderMode,
  ImProviderField
} from '../../../packages/platform-console/src/entities/im/providerChannels';
const field = (key: string, label: string, secret = false, required = true) => ({ key, label, secret, required });
const secret = (key: string, label: string, required = true) => field(key, label, true, required);
const method = (mode: ImProviderMode, ...fields: ImProviderField[]) => ({ mode, fields });
const bot = secret('botToken', '机器人令牌');
const webhook = secret('webhookToken', 'Webhook 校验令牌');
const botUser = field('botUserId', '机器人用户 ID');
const slack = [field('appId', 'Slack App ID'), botUser, bot];
const lark = [
  field('tenant_key', 'Tenant Key'),
  field('bot_user_id', '机器人 Open ID', false, false),
  secret('app_secret', 'App Secret')
];
const telegram = field('botUsername', '机器人用户名', false, false);
const qq = secret('app_secret', 'QQ 机器人 App Secret');
const group = [field('chat_id', '群聊 ID'), field('send_origin', '机器人发送 HTTPS 源站')];
const url = secret('send_url', '机器人发送地址');

function provider(
  id: string,
  label: string,
  accountLabel: string,
  enrollmentMode: ImProviderMode | null,
  ...modes: ImProvider['modes']
): ImProvider {
  return { id, label, accountLabel, enrollmentMode, modes };
}
// Only credential references are selected. No provider callbacks or external login pages are opened.
export const providerCatalog = [
  provider(
    'dingtalk',
    '钉钉',
    'App Key',
    'STREAM',
    method(
      'STREAM',
      field('corp_id', '钉钉企业 CorpId'),
      field('robot_code', '钉钉机器人 RobotCode'),
      field('card_template_id', '钉钉 AI 卡片模板 ID', false, false),
      secret('app_secret', '钉钉应用 Client Secret')
    )
  ),
  ...['feishu', 'lark'].map((id) =>
    provider(
      id,
      id === 'feishu' ? '飞书' : 'Lark',
      'App ID',
      'STREAM',
      method(
        'WEBHOOK',
        ...lark,
        secret('verification_token', 'Verification Token'),
        secret('encrypt_key', 'Encrypt Key')
      ),
      method('STREAM', ...lark)
    )
  ),
  provider(
    'wecom',
    '企业微信',
    '企业 ID / Bot ID',
    'STREAM',
    method(
      'WEBHOOK',
      field('agent_id', '应用 Agent ID'),
      secret('app_secret', '应用 Secret'),
      secret('token', '回调 Token'),
      secret('encrypt_key', 'EncodingAESKey')
    ),
    method('STREAM', secret('app_secret', '智能机器人 Secret'))
  ),
  provider(
    'slack',
    'Slack',
    'Workspace ID',
    null,
    method('WEBHOOK', ...slack, secret('signingSecret', '签名密钥')),
    method('STREAM', ...slack, secret('appToken', '应用级连接令牌'))
  ),
  provider(
    'telegram',
    'Telegram',
    'Bot ID',
    null,
    method('WEBHOOK', telegram, bot, secret('webhookSecret', 'Webhook 校验令牌')),
    method('POLLING', telegram, bot)
  ),
  provider(
    'mattermost',
    'Mattermost',
    'Team ID',
    null,
    method(
      'WEBHOOK',
      field('serverUrl', 'Mattermost HTTPS 地址'),
      botUser,
      field('triggerWord', '触发词', false, false),
      bot,
      webhook
    )
  ),
  provider(
    'wechat',
    '微信',
    'iLink Bot ID',
    'POLLING',
    method(
      'POLLING',
      secret('bot_token', '微信 iLink Bot Token'),
      field('owner_id', '微信 iLink 用户 ID', false, false),
      field('api_origin', '微信 iLink 服务地址', false, false)
    )
  ),
  provider('qqbot', 'QQ 机器人', 'App ID', 'STREAM', method('WEBHOOK', qq), method('STREAM', qq)),
  provider(
    'yunzhijia',
    '云之家',
    '机器人 ID',
    null,
    method('WEBHOOK', ...group, secret('app_secret', '签名 Secret'), url),
    method(
      'STREAM',
      ...group,
      url,
      field('media_app_id', '图片下载应用 ID', false, false),
      secret('media_app_secret', '图片下载应用 Secret', false)
    )
  )
];
