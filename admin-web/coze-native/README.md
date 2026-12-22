# SaaSForge 工作流画布

模板设计和运行态工作台使用 SaaSForge 所采用的 [Coze Studio 固定修订](https://github.com/coze-dev/coze-studio/tree/fefb05ff27be1da939612fbf9faf5db62583b8ae)。同源 iframe 使用 Coze 原生节点卡片、添加节点、连线、视图工具和快捷键。模板设计器也使用 Coze 原生节点侧栏、标题操作和宽度调整。连线字段映射复用同一侧栏布局。

画布消息只包含展示数据和图结构。控制台将 SaaSForge 属性表单挂载到对应侧栏，继续使用本地节点配置、字段契约、草稿校验、发布版本与权限。引用字段按来源节点展开，字段值仍按 SaaSForge 契约保存。工具栏检查结果可打开对应节点或连线并定位出错字段。试运行按钮打开 SaaSForge 的节点样例检查。运行态画布读取实例绑定的模板版本和节点执行状态。

节点属性分组直接使用固定修订中的 Coze `FormCard`，包含分组标题、说明提示和折叠区域。SaaSForge 表单只挂载到分组内容区，开始和结束节点按输入、输出参数组织。工具输入引用使用同版 `Cascader`，按 SaaSForge 分析结果生成来源与字段选项，并在选择时校验类型兼容性。

节点说明保存在节点扩展字段 `description`。属性表单的 Ant Design 弹层使用 iframe 文档定位并处理焦点，相关依赖补丁位于 [patches](../patches)。

## 构建

Vite 在启动开发服务或构建时验证 `bundle.sha256`，解包到 `admin-web/public/coze-workflow/`。日常构建直接使用仓库里的静态包。

变更上游修订或接入源码后，在仓库根目录重新生成静态包。脚本使用已校验的上游源码归档和上游锁文件。

```sh
coze_bundle_dir=$(mktemp -d)
bash admin-web/coze-native/build.sh "$coze_bundle_dir"
COPYFILE_DISABLE=1 tar -czf admin-web/coze-native/coze-workflow.tar.gz -C "$coze_bundle_dir" .
shasum -a 256 admin-web/coze-native/coze-workflow.tar.gz | cut -d ' ' -f 1 > admin-web/coze-native/bundle.sha256
```

许可和来源随产物一起发布。参见 [Apache 2.0](LICENSE-APACHE) 和 [NOTICE](NOTICE)。
