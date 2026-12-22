"""Apply the SaaSForge browser entry to the pinned Coze Studio source tree."""

import shutil
import sys
from pathlib import Path


overlay = Path(__file__).resolve().parent
source = Path(sys.argv[1]).resolve()
app = source / 'frontend/apps/coze-studio'
workflow = source / 'frontend/packages/workflow'
playground = workflow / 'playground/src'
icons = source / 'docker/volumes/minio/default_icon/workflow_icon'
public = app / 'public'
asset_prefix = '/coze-workflow/'


def replace(path, original, replacement):
    content = path.read_text()
    if replacement and replacement in content and (original not in content or original in replacement):
        return
    if content.count(original) != 1:
        raise ValueError(f'Expected one occurrence in {path}: {original!r}')
    path.write_text(content.replace(original, replacement, 1))


for filename, destination in [
    ('entry.tsx', app / 'src/index.tsx'),
    ('bridge.ts', playground / 'saasforge-bridge.ts'),
    ('nodes.tsx', playground / 'saasforge-nodes.tsx'),
    ('workspace.ts', playground / 'saasforge-workspace.ts'),
    ('line-insertion.ts', playground / 'saasforge-line-insertion.ts'),
    ('properties.tsx', playground / 'saasforge-properties.tsx'),
]:
    shutil.copy2(overlay / filename, destination)

workflow_icons = public / 'workflow-icons'
shutil.rmtree(workflow_icons, ignore_errors=True)
workflow_icons.mkdir(parents=True)
for name in ('start', 'end', 'input', 'condition', 'batch', 'variable-merge',
             'loop', 'question', 'output', 'http', 'plugin', 'llm', 'code', 'workflow'):
    filename = 'icon_input.jpg' if name == 'input' else f'icon-{name}.jpg'
    shutil.copy2(icons / filename, workflow_icons / f'icon-{name}.jpg')

registries = playground / 'nodes-v2/constants.ts'
replace(registries, 'export const NODES_V2 = [', 'const UPSTREAM_NODES_V2 = [')
replace(registries, 'export const NODE_V2_TYPES =', '''import { saasforgeNodeRegistries } from '@/saasforge-nodes';
export const NODES_V2 = saasforgeNodeRegistries();
export const NODE_V2_TYPES =''')

node_content = playground / 'components/node-render/node-render-new/content/index.tsx'
replace(node_content, 'export function Content() {', '''import { SaaSForgeNodeContent } from '@/saasforge-nodes';

export function Content() {
  return <SaaSForgeNodeContent className={styles.wrapper} />;
}

function UpstreamContent() {''')

palette = playground / 'components/node-panel/hooks/use-template-node-list.ts'
replace(palette, "import { type NodeCategory } from '@/typing';",
        "import { type NodeCategory } from '@/typing';\nimport { useCatalog } from '@/saasforge-bridge';")
text = palette.read_text()
start = text.index('    getEnabledNodeTypes({')
end = text.index('    isSupportImageflowNodes,\n  );', start)
palette.write_text(text[:start] + '    useCatalog().filter(template => template.enabled).map(template => template.type as StandardNodeType),\n' + text[end:])
replace(app / 'rsbuild.config.ts', '  server: {', f"  output: {{ assetPrefix: '{asset_prefix}' }},\n  server: {{")
replace(app / 'src/global.less', '  min-width: 1200px;', '  min-width: 0;')
replace(app / 'src/global.less', '  min-height: 600px;', '  min-height: 0;')
index_html = app / 'index.html'
if 'http-equiv="Content-Security-Policy"' not in index_html.read_text():
    replace(index_html, '<head>', '''<head>
    <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; media-src 'self' data: blob:; worker-src 'self' blob:; connect-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'">''')
# The pinned editor uses Ajv to compile user-defined form schemas at runtime.
replace(index_html, "script-src 'self' 'wasm-unsafe-eval'", "script-src 'self' 'unsafe-eval' 'wasm-unsafe-eval'")
replace(index_html, '    <meta charset="UTF-8" />', '''    <meta charset="UTF-8" />
    <meta name="coze-studio-revision" content="fefb05ff27be1da939612fbf9faf5db62583b8ae" />''')

root = playground / 'workflow-playground.tsx'
text = root.read_text()
if '  const { spaceList, setSpace, fetchSpaces, checkSpaceID, inited } =' in text:
    start = text.index('  const { spaceList, setSpace, fetchSpaces, checkSpaceID, inited } =')
    stop = text.index('  return (\n    <DndProvider', start)
    text = text[:start] + '  const preset = useWorkflowPreset(props);\n\n' + text[stop:]
    text = text.replace('  console.log(\'debugger workflow playground\');\n', '')
    text = text.replace('forwardRef, useEffect, type', 'forwardRef, type')
    text = text.replace("import { useShallow } from 'zustand/react/shallow';\n", '')
    text = text.replace("import { useSpaceStore } from '@coze-arch/bot-studio-store';\n", '')
    text = text.replace("import { PUBLIC_SPACE_ID } from '@coze-workflow/base/constants';\n", '')
    text = text.replace('spaceId = PUBLIC_SPACE_ID', "spaceId = ''")
    text = text.replace('spaceList={spaceList}', 'spaceList={[]}')
    root.write_text(text)
replace(root, 'import { GlobalError } from \'@coze-foundation/layout\';', '// The host owns platform navigation.')
replace(root, 'FallbackComponent={() => (IS_BOT_OP ? null : <GlobalError />)}', '''FallbackComponent={({ error }) => (
        <div role="alert" className="p-4">{error?.message || '工作流编辑器加载失败。'}</div>
      )}''')

state = playground / 'entities/workflow-global-state-entity.ts'
text = state.read_text()
if '    const isVcsMode = workflowInfo.collaborator_mode' in text:
    start = text.index('    /** Determine whether the process is in preview state')
    stop = text.index('    const jsonStr = workflowInfo?.schema_json;', start)
    text = text[:start] + '    const preview = !!this.config.playgroundProps.readonly;\n\n' + text[stop:]
    text = text.replace('    // Load workflow tcc configuration\n    await Promise.all([this.setSpaceInfo()]);\n\n', '')
    state.write_text(text)


container = playground / 'components/workflow-container/index.tsx'
replace(container, '  const scrollToNode = useScrollToNode();',
        '  const scrollToNode = useScrollToNode();\n  useSaaSForgeWorkspace();')
replace(container, "import { AddNodeModalProvider } from '@/contexts/add-node-modal-context';",
        "import { AddNodeModalProvider } from '@/contexts/add-node-modal-context';\nimport { useSaaSForgeWorkspace } from '@/saasforge-workspace';")
replace(container, '    const showTemplatePreview = !isBindDouyin;', '    const showTemplatePreview = false;')
replace(container, '            <RetrieveBanner />\n', '            {/* SaaSForge owns the resource lifecycle. */}\n')
replace(container, '            {!workflowState.projectId && <ModifyBanner />}\n', '            {/* SaaSForge owns governance commands. */}\n')


float_layout = container.with_name('workflow-float-layout.tsx')
if '      [LayoutPanelKey.NodeForm]: () => null,' in float_layout.read_text():
    replace(float_layout, '      [LayoutPanelKey.NodeForm]: () => null,', '''      [LayoutPanelKey.NodeForm]: (p: NodeFormPanelProps) => (
        <NodeFormPanel {...p} />
      ),''')
replace(float_layout, "import { LayoutPanelKey } from '@/constants';",
        "import { LayoutPanelKey } from '@/constants';\nimport { EDGE_PROPERTIES_PANEL, SaaSForgeEdgeProperties } from '@/saasforge-properties';")
replace(float_layout, '      ...components,', '''      ...components,
      [EDGE_PROPERTIES_PANEL]: (p: { identity: string }) => <SaaSForgeEdgeProperties {...p} />,''')

node_sheet = playground / 'components/node-side-sheet/index.tsx'
replace(node_sheet, "import styles from './index.module.less';", '''import { Header } from '../node-render/node-render-new/header';
import { SaaSForgePropertiesSlot } from '@/saasforge-properties';

import styles from './index.module.less';''')
replace(node_sheet, '                    <NodeRender node={node} />', '''                    <div className="sticky top-0 z-10 coz-bg-plus" data-workflow-field="nodeName">
                      <Header />
                    </div>
                    <SaaSForgePropertiesSlot identity={JSON.stringify(['node', node.id])} />''')
replace(node_sheet, '  NodeRender,\n', '')
close_button = playground / 'form-extensions/components/node-header/components/close-button.tsx'
replace(close_button, '        onClick={handleClose}', '        aria-label="关闭节点属性"\n        onClick={handleClose}')
node_header = close_button.parent.parent / 'index.tsx'
replace(node_header, '                  icon={<IconCozMore />}', '                  aria-label="节点操作"\n                  icon={<IconCozMore />}')
form_card = playground / 'form-extensions/components/form-card/index.tsx'
replace(form_card, '            onClick={e => {\n              if (!collapsible)', '''            tabIndex={collapsible && className === 'saasforge-native-property-card' ? 0 : undefined}
            aria-expanded={className === 'saasforge-native-property-card' ? isOpen : undefined}
            onKeyDown={event => {
              if (className === 'saasforge-native-property-card' && event.target === event.currentTarget
                && (event.key === 'Enter' || event.key === ' ')) {
                event.preventDefault();
                setIsOpen(!isOpen);
              }
            }}
            onClick={e => {
              if (!collapsible)''')
replace(form_card, '          <div\n            className={classNames({\n              [s[\'overflow-content\']]', '''          <div
            {...(className === 'saasforge-native-property-card' && !isOpen ? { inert: '', 'aria-hidden': true } : {})}
            className={classNames({
              [s['overflow-content']]''')
resize_width = playground / 'components/resizable-side-panel/utils.ts'
replace(resize_width, 'Math.max(MIN_WIDTH, Math.min(max, width))', 'Math.min(max, Math.max(MIN_WIDTH, width))')
resizer = resize_width.with_name('use-resizable.ts')
replace(resizer, '    minWidth: MIN_WIDTH,', '    minWidth: Math.min(MIN_WIDTH, max),')
node_render = playground / 'components/node-render/node-render-new/index.tsx'
replace(node_render, "import { LayoutPanelKey } from '@/constants';",
        "import { LayoutPanelKey } from '@/constants';\nimport { inspectProperties } from '@/saasforge-bridge';")
replace(node_render, 'if (globalState.viewStatus !== WorkflowExecStatus.EXECUTING && !isError)',
        'if (inspectProperties && globalState.viewStatus !== WorkflowExecStatus.EXECUTING && !isError)')

single_trial = playground / 'components/test-run/test-run-button/single-node.tsx'
single_trial_header = single_trial.read_text().split('import React', 1)[0].split('import { useEntityFromContext', 1)[0]
single_trial.write_text(single_trial_header + '''import { useEntityFromContext, useService, WorkflowDocument, type WorkflowNodeEntity } from '@flowgram-adapter/free-layout-editor';
import { StandardNodeType } from '@coze-workflow/base';
import { IconButton, Tooltip } from '@coze-arch/coze-design';
import { IconCozPlayFill } from '@coze-arch/coze-design/icons';

import { openTrial, readonly } from '@/saasforge-bridge';
import { useNodeRenderScene } from '@/hooks';

export function TestRunSingleNodeButton() {
  const node = useEntityFromContext<WorkflowNodeEntity>();
  const document = useService<WorkflowDocument>(WorkflowDocument);
  const { isNodeSideSheet } = useNodeRenderScene();
  if (!isNodeSideSheet || readonly || node.flowNodeType === StandardNodeType.Start || node.flowNodeType === StandardNodeType.End) return null;
  return (
    <Tooltip content="试运行此节点">
      <IconButton
        aria-label="试运行此节点"
        icon={<IconCozPlayFill />}
        color="secondary"
        onClick={event => {
          event.stopPropagation();
          void openTrial(() => document.toJSON(), node.id).catch(() => {});
        }}
      />
    </Tooltip>
  );
}
''')

toolbar = playground / 'components/toolbar/components/tools.tsx'
replace(toolbar, '        <Comment />\n', '')
toolbar_style = toolbar.with_name('tools.module.less')
replace(toolbar_style, '  min-width: 360px;', '  min-width: 0;')
replace(toolbar_style, '    column-gap: 4px;\n  }\n}', '''    column-gap: 4px;

    &:empty {
      display: none;
    }
  }
}

@media (max-width: 359px) {
  .tools-wrap {
    justify-content: center;
  }

  .tools-section {
    flex-wrap: wrap;
    justify-content: center;
    max-width: 100%;
    min-height: 40px;
    height: auto;
  }
}''')


trial = playground / 'components/test-run/test-run-button/start-test-run-button.tsx'
header = trial.read_text().split('import React', 1)[0]
trial.write_text(header + '''import { useService, WorkflowDocument } from '@flowgram-adapter/free-layout-editor';
import { BaseTestButton } from '@coze-workflow/test-run';
import { I18n } from '@coze-arch/i18n';
import { type ButtonProps } from '@coze-arch/coze-design';

import { openTrial, readonly } from '@/saasforge-bridge';

export const StartTestRunButton = (props: Pick<ButtonProps, 'size'>) => {
  const document = useService<WorkflowDocument>(WorkflowDocument);
  return (
    <BaseTestButton disabled={readonly} onClick={() => { void openTrial(() => document.toJSON()).catch(() => {}); }} {...props}>
      {I18n.t('workflow_detail_title_testrun')}
    </BaseTestButton>
  );
};
''')

transport = workflow / 'base/src/api/index.ts'
text = transport.read_text()
if 'const workflowOperationApiNameMap' in text:
    start = text.index('/** Operating the interface platform')
    text = text[:start] + '''import { workflowCall } from '../../../playground/src/saasforge-bridge';

export const workflowApi = new Proxy({} as typeof archWorkflowApi, {
  get: (_target, name: string) => () => workflowCall(name),
});
'''
    text = text.replace('import { workflowApi as archWorkflowApi }', 'import { type workflowApi as archWorkflowApi }')
    transport.write_text(text)

layout = playground / 'shortcuts/contributions/layout/index.ts'
replace(layout, "import { safeFn } from '../../utils';",
        "import { runCanvasLayout } from '@/saasforge-bridge';\nimport { safeFn } from '../../utils';")
replace(layout, '  public async autoLayout(): Promise<void> {', '''  public autoLayout(): Promise<void> {
    return runCanvasLayout(() => this.applyLayout());
  }
  private async applyLayout(): Promise<void> {''')
replace(layout, '    const endPositions = nodes.map(this.getNodePosition);', '''    if (this.globalState.readonly) return;
    const endPositions = nodes.map(this.getNodePosition);''')


save = playground / 'services/workflow-save-service.ts'
replace(save, '      await this.loadGlobalVariables(workflowJSON);\n\n      await this.modelsService.load();',
        '      // The host owns resource resolution.')
replace(save, '      await this.operationService.save(json, this.ignoreStatusTransfer);',
        '      // The host owns explicit draft persistence.')
replace(save, '      await this.globalState.reload();\n',
        '      // SaaSForge refreshes the document after an explicit reload.\n')
replace(save, '''      // Only with permission can it be automatically saved.
      if (!this.globalState.readonly) {
        this.saveOnChangeDisposable = doc.onContentChange(
          this.listenContentChange,
        );
      }''', '      // SaaSForge subscribes to the editor document and owns saving.')

paste = playground / 'shortcuts/contributions/paste/index.ts'
replace(paste, '    const { source, json: rawJSON } = data;', '''    const { source, json: rawJSON } = data;
    if (source.workflowId !== this.globalState.workflowId) {
      for (const node of rawJSON.nodes) {
        if (node.data) delete node.data.saasforgeOrigin;
      }
    }''')

copy = playground / 'shortcuts/contributions/copy/index.ts'
replace(copy, '    const json = await this.toJSON(validNodes);', '''    const serialized = await this.toJSON(validNodes);
    const json = {
      ...serialized,
      nodes: serialized.nodes.map(node => ({
        ...node,
        data: node.data && { ...node.data, saasforgeOrigin: node.id },
      })),
    };''')

palette_list = playground / 'components/node-panel/components/list.tsx'
replace(palette_list, 'style={{ height: adaptiveHeight, width: PANEL_WIDTH }}',
        "style={{ height: adaptiveHeight, width: PANEL_WIDTH, maxWidth: 'calc(100vw - 24px)' }}")
palette_style = palette_list.with_name('styles.module.less')
replace(palette_style, '  width: 204px;', '  width: 100%;\n  min-width: 0;')

line_insert = playground / 'components/line-add-button/index.tsx'
replace(line_insert, "import { WorkflowCustomDragService } from '@/services';",
        "import { insertSaaSForgeNodeAtLine } from '@/saasforge-line-insertion';")
replace(line_insert, '  const dragService = useService(WorkflowCustomDragService);\n', '')
replace(line_insert, '  const { fromPort, toPort } = line;\n', '')
text = line_insert.read_text()
start = text.index('      onClick={async () => {')
end = text.index('\n      }}', start) + len('\n      }}')
line_insert.write_text(text[:start] + '      onClick={() => { void insertSaaSForgeNodeAtLine(line, nodePanelService, mid); }}' + text[end:])
