import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { Flex } from 'antd';

import { ContractInstancePanel } from '../../features/contract/instance/ContractInstancePanel';
import { SigningIdentityPanel } from '../../features/contract/signing-identity/SigningIdentityPanel';
import { ContractTemplatePanel } from '../../features/contract/template/ContractTemplatePanel';
import { usePermission } from '../../features/permissions/usePermission';
import { useConsoleTab } from '../../shared/hooks/useConsoleTab';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';

export type ContractPageTabKey = 'template' | 'identity' | 'instance';

type ContractsPageProps = {
  allowedTabs?: ContractPageTabKey[];
  title?: string;
  description?: string;
};

const defaultAllowedTabs: ContractPageTabKey[] = ['template', 'identity', 'instance'];
const defaultDescription = '维护 App 共用的我方签署身份与合同业务定义；合同实例保存签约时快照，eSign 仅承接供应商运行时。';

export function ContractsPage({
  allowedTabs = defaultAllowedTabs,
  title = '合同管理',
  description = defaultDescription
}: ContractsPageProps = {}) {
  const allowedTabSet = new Set(allowedTabs);
  const canReadTemplates = usePermission(['contract:template:read']);
  const canReadIdentities = usePermission(['contract:signing-identity:read']);
  const canReadInstances = usePermission(['contract:instance:read']);
  const tabs = [
    { key: 'template', label: '合同模板', children: <ContractTemplatePanel />, visible: canReadTemplates },
    { key: 'identity', label: '签署身份', children: <SigningIdentityPanel />, visible: canReadIdentities },
    { key: 'instance', label: '合同实例', children: <ContractInstancePanel />, visible: canReadInstances }
  ].filter((item) => allowedTabSet.has(item.key as ContractPageTabKey) && item.visible);

  const [activeTab, setActiveTab] = useConsoleTab(tabs.map(tab => tab.key), tabs[0]?.key ?? '');

  return (
    <Flex vertical gap={8}>
      <ConsolePageHeader title={title} description={description} />
      <ConsoleTabs tabListLabel="合同管理"
        destroyOnHidden
        activeKey={activeTab}
        onChange={setActiveTab}
        items={tabs}
      />
    </Flex>
  );
}

export function ContractInstancesPage() {
  return (
    <ContractsPage
      allowedTabs={['instance']}
      title="合同实例"
      description="查看合同实例、签约快照和电子签运行状态；模板和签署身份配置仅在平台配置中维护。"
    />
  );
}
