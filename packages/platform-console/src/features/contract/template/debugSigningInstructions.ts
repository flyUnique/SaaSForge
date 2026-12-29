import { createContext } from 'react';

/** The host supplies the disclosure that matches its signing service. */
export const ContractDebugSigningInstructions = createContext({
  title: '调试会创建一条真实合同实例',
  description:
    '系统会复用发布版本样例数据和默认我方签署配置，走合同生成、PDF 文件、eSign 发起、回调归档的完整链路；供应商内部 ID 仍只留存在 eSign 模块。',
  accountTitle: '填写业务相对方真实签署账号',
  accountDescription:
    '样例数据只用于填充合同正文，不会作为 eSign 签署参数。请在这里填写本次调试运行时的真实业务相对方手机号或邮箱；我方签署主体、签署人授权和印章仍使用模板发布版本绑定的默认配置。',
  namePlaceholder: '请输入真实签署人姓名',
  organizationPlaceholder: '请输入真实机构名称',
  accountError: '请填写调试运行时业务相对方真实签署账号。',
  created: '调试合同已创建，正在生成并发起签署'
});
