import { createRoot } from 'react-dom/client';
import { MemoryRouter } from 'react-router-dom';

import { initI18nInstance } from '@coze-arch/i18n/raw';
import { dynamicImportMdBoxStyle } from '@coze-arch/bot-md-box-adapter/style';
import { pullFeatureFlags, type FEATURE_FLAGS } from '@coze-arch/bot-flags';
import { call, embedded, initialize, readonly, workflowId } from '../../../packages/workflow/playground/src/saasforge-bridge';
import './global.less';

const root = document.getElementById('root');
if (!root) throw new Error('编辑器根节点不存在。');

async function mount(element: HTMLElement) {
  if (!embedded) {
    element.textContent = '请从 SaaSForge 控制台 打开工作流编辑器。';
    return;
  }
  pullFeatureFlags({
    timeout: 4000,
    fetchFeatureGating: () => Promise.resolve({} as FEATURE_FLAGS),
  });
  await initI18nInstance({ lng: 'zh-CN' });
  dynamicImportMdBoxStyle();
  await initialize();
  const { WorkflowPlayground } = await import('../../../packages/workflow/playground/src/workflow-playground');
  // Load Coze's Tailwind utilities after the native controls' Semi styles.
  await import('./index.less');

  createRoot(element).render(
    <MemoryRouter>
      <WorkflowPlayground
        workflowId={workflowId}
        readonly={readonly}
        disabledSingleNodeTest
        disableGetTestCase
        onInit={() => {
          void call('ready').catch(console.error);
        }}
        renderHeader={() => null}
      />
    </MemoryRouter>,
  );
}

void mount(root).catch(error => {
  root.textContent = '工作流编辑器加载失败。';
  console.error(error);
});
