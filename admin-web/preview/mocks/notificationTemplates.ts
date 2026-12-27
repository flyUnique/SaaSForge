import { toRecord } from '../../../packages/platform-console/src/features/messages/messageObjectValues';
import {
  smsConfigKeys,
  templateConfigIssue
} from '../../../packages/platform-console/src/features/messages/messageTemplateConfig';
import { recentlyUpdatedFirst, keywordMatches, pageOf, MockFailure, type Fields } from './runtime';

export function notificationPublicationActions(draft: boolean) {
  return [{ action: 'PUBLISH', label: '发布', available: draft, reason: draft ? undefined : '仅草稿可发布' }];
}

// As with PinyinCodeGenerator, transliterate individual characters and discard punctuation.
async function generateCode(name: string) {
  const { pinyin } = await import('pinyin-pro');
  const code = Array.from(name)
    .filter((char) => /[\p{L}\p{Nd}]/u.test(char))
    .map((char) => pinyin(char, { toneType: 'none', v: 'u:' }))
    .join('')
    .toUpperCase();
  if (!code) throw new MockFailure('请填写模板编码或可生成编码的名称');
  return code;
}

function checkTemplateConfig(body: Fields) {
  const invalid = (message: string) => new MockFailure(message, 400, 'NOTIFICATION_TEMPLATE_CONFIG_INVALID');
  let config: Fields | undefined;
  try {
    config = toRecord(JSON.parse(String(body.configPayload ?? '').trim() || '{}'));
  } catch {
    throw invalid('模板配置必须是 JSON 对象');
  }
  if (!config) throw invalid('模板配置必须是 JSON 对象');
  const issue = templateConfigIssue(config);
  if (issue) throw invalid(issue.message);
  const channels = Array.isArray(body.channels) ? body.channels : [];
  if (!channels.includes('SMS') && (body.providerTemplateId != null || smsConfigKeys.some((key) => key in config))) {
    throw invalid('短信配置需要选择短信渠道');
  }
  if (!channels.includes('EMAIL') && 'email' in config) throw invalid('邮件配置需要选择邮件渠道');
  if (!channels.includes('INBOX') && 'actionPayload' in config) throw invalid('站内跳转需要选择站内信渠道');
  return JSON.stringify(config);
}

export function createNotificationTemplates(templates: Fields[], next: () => string) {
  const scoped = (owner: string | null) =>
    templates.filter((row) => row.tenantId === owner).sort((a, b) => Number(b.version) - Number(a.version));
  function published(owner: string | null, binding: Fields) {
    const matches = (row: Fields) =>
      row.status === 'PUBLISHED' &&
      row.templateCode === binding.templateCode &&
      (row.channels as unknown[]).includes(binding.channel);
    return scoped(owner).find(matches) ?? (owner === null ? undefined : scoped(null).find(matches));
  }

  function list(owner: string | null, params: URLSearchParams) {
    const status = params.get('status');
    const channel = params.get('channel');
    const groups = new Map<string, Fields[]>();
    for (const row of scoped(owner)) {
      const key = String(row.templateCode);
      const group = groups.get(key) ?? [];
      group.push(row);
      groups.set(key, group);
    }
    // MessageTemplateListAggregator selects a head before applying the keyword and channel filters.
    const items = [...groups.values()]
      .flatMap((group) => {
        const published = group.find((row) => row.status === 'PUBLISHED');
        const head = status
          ? group.find((row) => row.status === status)
          : (group.find((row) => row.status === 'DRAFT') ?? published ?? group[0]);
        if (
          !head ||
          !keywordMatches(params, [String(head.templateCode), String(head.templateName)]) ||
          (channel && !(head.channels as string[]).includes(channel))
        )
          return [];
        return [
          {
            ...head,
            latestVersion: group[0].version,
            livePublishedVersion: published?.version,
            versionCount: group.length
          } as Fields
        ];
      })
      .sort(recentlyUpdatedFirst);
    return pageOf(items, params);
  }

  async function save(body: Fields, owner: string | null, current?: Fields) {
    const templateCode =
      body.templateCode ?? current?.templateCode ?? (await generateCode(String(body.templateName ?? '')));
    const version = body.version ?? current?.version ?? 1;
    if (typeof version !== 'number' || !Number.isInteger(version) || version < 1 || version > 2147483647)
      throw new MockFailure('请输入有效的模板版本号');
    if (current && (current.status !== 'DRAFT' || templateCode !== current.templateCode || version !== current.version))
      throw new MockFailure('只能修改草稿内容，模板编码和版本号不可更改', 409);
    if (!current && scoped(owner).some((row) => row.templateCode === templateCode && row.version === version))
      throw new MockFailure('模板编码和版本号已存在', 409);
    const configPayload = checkTemplateConfig(body);
    const at = new Date().toISOString();
    const item: Fields = {
      ...body,
      configPayload,
      appId: '10',
      tenantId: owner,
      id: current?.id ?? next(),
      templateCode,
      version,
      languageTag: body.languageTag ?? 'zh-CN',
      status: 'DRAFT',
      createdAt: current?.createdAt ?? at,
      createdBy: current?.createdBy ?? '1001',
      updatedBy: '1001',
      updatedAt: at,
      versionNo: current ? String(Number(current.versionNo) + 1) : '0'
    };
    if (current) templates[templates.indexOf(current)] = item;
    else templates.unshift(item);
    return item;
  }
  function changeStatus(row: Fields, status: 'PUBLISHED' | 'ARCHIVED') {
    if (row.status === 'ARCHIVED' || (status === 'PUBLISHED' && row.status !== 'DRAFT'))
      throw new MockFailure('模板状态已变更', 409);
    const at = new Date().toISOString();
    return Object.assign(row, {
      status,
      updatedAt: at,
      updatedBy: '1001',
      versionNo: String(Number(row.versionNo) + 1),
      ...(status === 'PUBLISHED' ? { publishedAt: at, publishedBy: '1001' } : {})
    });
  }

  function revisions(owner: string | null, code: string) {
    return scoped(owner)
      .filter((row) => row.templateCode === code)
      .map((row) => ({
        id: String(row.id),
        revisionNo: Number(row.version),
        versionNo: row.id + ':' + row.versionNo,
        status: String(row.status),
        // The runtime picks a published version per channel. There is no single effective template.
        native: true,
        changedAt: String(row.updatedAt),
        snapshot: {
          templateName: row.templateName,
          channels: row.channels,
          messageType: row.messageType,
          contentFormat: row.contentFormat,
          languageTag: row.languageTag,
          subjectTemplate: row.subjectTemplate ?? null,
          bodyTemplate: row.bodyTemplate,
          providerTemplateId: row.providerTemplateId ?? null,
          variablesSchema: JSON.parse(String(row.variablesSchema)),
          configPayload: JSON.parse(String(row.configPayload))
        },
        actions: notificationPublicationActions(row.status === 'DRAFT'),
        apply: () => changeStatus(row, 'PUBLISHED')
      }));
  }

  return { scoped, published, list, save, changeStatus, revisions };
}
