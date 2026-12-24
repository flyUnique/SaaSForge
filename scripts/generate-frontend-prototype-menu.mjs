#!/usr/bin/env node
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const sourcePath = resolve(root, 'packages/platform-console/src/iam/console-menus.json');
const outputPath = resolve(root, 'admin-web/preview/prototype-menu-manifest.json');
const catalog = JSON.parse(readFileSync(sourcePath, 'utf8'));
const rbac = catalog.businessMenus.find((item) => item.key === 'rbac');
// The same two tabs live under their respective business and platform hosts.
const platformRbac = { path: '/platform/rbac', group: '系统管理' };
const sourcePlatformMenus = [...catalog.platformMenus, {
  ...rbac, ...platformRbac, children: rbac.children.map((child) => ({ ...child, ...platformRbac }))
}];

const simplify = (item) => ({
  key: item.key,
  label: item.label,
  path: item.path,
  group: item.group,
  description: item.description,
  children: item.children?.map(simplify)
});

const platformMenus = [];
let messagingWorkspaceAdded = false;
let credentialWorkspaceAdded = false;
for (const item of sourcePlatformMenus) {
  if (item.messagingTab) {
    if (!messagingWorkspaceAdded && item.messagingTab === 'connections') {
      platformMenus.push({
        key: 'messaging',
        label: '消息队列',
        path: '/platform/messaging',
        group: item.group,
        description: '维护消息集群、发送目标和消费订阅'
      });
      messagingWorkspaceAdded = true;
    }
    continue;
  }
  if (item.credentialTab) {
    if (!credentialWorkspaceAdded && item.credentialTab === 'tenant') {
      platformMenus.push({
        key: 'credentials',
        label: '凭据与外部账号',
        path: '/platform/credentials',
        group: item.group,
        description: '维护认证材料与外部站点账号'
      });
      credentialWorkspaceAdded = true;
    }
    continue;
  }
  platformMenus.push(item);
}

const output = {
  version: 1,
  generatedFrom: [
    'packages/platform-console/src/iam/console-menus.json',
    'admin-web/src/features/menu/adminMenu.tsx',
    'admin-web/src/layouts/AdminLayout/AdminLayout.tsx',
    'admin-web/src/layouts/PlatformLayout/PlatformLayout.tsx'
  ],
  areas: [
    { key: 'business', label: '业务后台', subtitle: '平台管理后台', menus: catalog.businessMenus.map(simplify) },
    { key: 'platform', label: '平台配置', subtitle: '控制台', menus: platformMenus.map(simplify) }
  ]
};

writeFileSync(outputPath, `${JSON.stringify(output, null, 2)}\n`);
console.log(`Generated prototype navigation for ${output.areas.reduce((count, area) => count + area.menus.length, 0)} production menu entries.`);
