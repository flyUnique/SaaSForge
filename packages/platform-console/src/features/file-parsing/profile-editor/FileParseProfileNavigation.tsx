import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import type { ReactNode } from 'react';
import { Children } from 'react';
import { LeftOutlined, RightOutlined } from '@ant-design/icons';
import { Button, Space, Typography } from 'antd';
import './fileParseProfileEditor.css';

export const profileEditorPages = ['input', 'stages', 'output', 'quality'] as const;
export type FileParseProfileEditorPage = typeof profileEditorPages[number];
export const profileEditorPageTitles = ['输入策略', '阶段处理', '输出结构', '质量与留存'];

export function FileParseProfileSections({ page, onChange, children, navigation = 'tabs' }: { navigation?: 'tabs' | 'content'; page: FileParseProfileEditorPage; onChange: (page: FileParseProfileEditorPage) => void; children: ReactNode }) {
  const sections = Children.toArray(children);
  return <ConsoleTabs tabListLabel="配置分区" renderTabBar={navigation === 'content' ? () => <></> : undefined} className="file-parse-profile-sections" aria-label="配置分区" size="small" activeKey={page}
    destroyOnHidden={false} onChange={key => onChange(key as FileParseProfileEditorPage)}
    items={profileEditorPageTitles.map((label, index) => ({ key: profileEditorPages[index]!, label, children: sections[index], forceRender: true }))} />;
}

export function FileParseProfileNavigation({ page, onChange, left, actions, busy = false }: {
  page: FileParseProfileEditorPage; onChange: (page: FileParseProfileEditorPage) => void; left?: ReactNode; actions?: ReactNode; busy?: boolean;
}) {
  const index = profileEditorPages.indexOf(page);
  return <div className="file-parse-profile-footer">
    <div className="file-parse-profile-footer__status">{left ?? <Typography.Text type="secondary">{profileEditorPageTitles[index]}</Typography.Text>}</div>
    <Space className="file-parse-profile-footer__steps" size={6} role="group" aria-label="配置分区导航">
      <Button aria-label="上一步" title="上一步" icon={<LeftOutlined />} disabled={busy || index === 0} onClick={() => onChange(profileEditorPages[index - 1]!)}><span className="file-parse-profile-footer__step-label">上一步</span></Button>
      {index < profileEditorPages.length - 1 && <Button aria-label="下一步" title="下一步" icon={<RightOutlined />} iconPosition="end" type={actions ? 'default' : 'primary'} disabled={busy} onClick={() => onChange(profileEditorPages[index + 1]!)}><span className="file-parse-profile-footer__step-label">下一步</span></Button>}
    </Space>
    {actions && <div className="file-parse-profile-footer__actions">{actions}</div>}
  </div>;
}

export function profilePageForField(name: Array<string | number>): { page: FileParseProfileEditorPage; stageCode?: string } {
  if (name[0] === 'stages') return { page: 'stages', stageCode: String(name[1] ?? '') };
  if (['minQualityScore', 'reviewRequired', 'intermediateDays'].includes(String(name[0]))) return { page: 'quality' };
  return { page: 'input' };
}
