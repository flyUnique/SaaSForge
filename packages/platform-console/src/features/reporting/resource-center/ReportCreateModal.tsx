import { choiceGroupLabel } from '../../../shared/design/choiceGroupLabel';
import { ApiError } from '../../../shared/api/httpClient';
import { DraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { Alert, Form, Input, Modal, Radio } from 'antd';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';

type ReportCreateFormValues = {
  code: string;
  name: string;
  description?: string;
};

type ReportCreateModalProps = {
  open: boolean;
  confirmLoading?: boolean;
  onCancel: () => void;
  onCreate: (values: ReportCreateFormValues & { definition: ReportDefinitionPayload }) => Promise<void>;
};

export function createEmptyReportDefinition(name: string, example = false): ReportDefinitionPayload {
  const sheetKey = 'sheet_1';
  return {
    schemaVersion: 1,
    title: name,
    parameters: [],
    datasets: [],
    workbook: {
      sheets: [{
        sheetKey,
        title: 'Sheet1',
        cells: example ? [
          starterNumberCell(sheetKey, 'profit_rate', 3, 4, 0),
          starterNumberCell(sheetKey, 'margin_base', 3, 1, 100),
          starterNumberCell(sheetKey, 'revenue_total', 3, 3, 25)
        ] : [],
        mergedRanges: [],
        repeatRegions: []
      }]
    },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function starterNumberCell(
  sheetKey: string,
  cellKey: string,
  rowIndex: number,
  columnIndex: number,
  value: number
): ReportDefinitionPayload['workbook']['sheets'][number]['cells'][number] {
  return {
    cellKey,
    position: { sheetKey, rowIndex, columnIndex },
    kind: 'VALUE',
    valueType: 'NUMBER',
    literal: { type: 'NUMBER', value },
    style: {
      bold: false,
      italic: false,
      horizontalAlignment: 'LEFT',
      verticalAlignment: 'TOP',
      border: 'NONE',
      fill: 'NONE',
      visible: true
    }
  };
}

export function ReportCreateModal({ open, confirmLoading, onCancel, onCreate }: ReportCreateModalProps) {
  const [form] = Form.useForm<ReportCreateFormValues & { template: 'empty' | 'example' }>();
  useOverlayFocusRestore(open);
  const template = Form.useWatch('template', form);

  const editor = useEditorInteraction({ open, busy: confirmLoading, isDirty: () => form.isFieldsTouched(), onClose: () => { form.resetFields(); onCancel(); } });
  function submit() {
    return editor.submit(async isCurrent => {
      const { code, name, description, template } = await form.validateFields();
      try {
        await onCreate({
          code: code.trim(), name: name.trim(), description: description?.trim() || undefined,
          definition: createEmptyReportDefinition(name.trim(), template === 'example')
        });
      } catch (error) {
        if (!isCurrent()) return;
        if (!(error instanceof ApiError) || error.code !== 'REPORT_STATE_CONFLICT') throw error;
        editor.reportFieldError(form, 'code', '创建冲突，请检查编码是否已被使用，包括已归档的报表。');
      }
    }, form);
  }

  return (
    <Modal
      title="新建报表"
      open={open}
      afterOpenChange={visible => {
        if (visible && !editor.pending && !form.isFieldsTouched() && !document.activeElement?.closest('[role="dialog"] :is(input, textarea, button)')) {
          form.scrollToField('name', { focus: true });
        }
      }}
      okText="创建"
      cancelText="取消"
      confirmLoading={editor.pending}
      maskClosable={!editor.pending}
      keyboard={!editor.pending}
      closable={!editor.pending}
      cancelButtonProps={{ disabled: editor.pending }}
      onCancel={() => void editor.close()}
      onOk={() => void submit()}
      okButtonProps={{ 'aria-label': '创建', autoInsertSpace: false }}
      destroyOnHidden
    >
      <DraftNavigationGuard blocked={editor.dirty} pending={editor.pending} />
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Form form={form} layout="vertical" disabled={editor.pending} scrollToFirstError={{ focus: true }}
        onValuesChange={() => { editor.markDirty(); editor.setError(undefined); }}
        initialValues={{ template: 'empty' }} onFinish={() => void submit()}>
        <Form.Item label="名称" name="name" rules={[{ required: true, whitespace: true, message: '请输入名称' }]}>
          <Input autoComplete="off" maxLength={200} placeholder="例如，门店销售月报" />
        </Form.Item>
        <Form.Item label="编码" name="code" rules={[{ required: true, whitespace: true, message: '请输入编码' }]}
          extra="用于识别报表和生成运行链接">
          <Input autoComplete="off" maxLength={128} placeholder="例如，monthly-sales" />
        </Form.Item>
        <Form.Item {...choiceGroupLabel} label="起始内容" name="template" extra={template === 'example'
          ? '将填入 B4 = 100、D4 = 25、E4 = 0，方便练习公式。' : '从一张空白工作表开始。'}>
          <Radio.Group {...{ role: 'radiogroup' }} aria-label="起始内容" options={[{ value: 'empty', label: '空白工作簿' }, { value: 'example', label: '示例工作簿' }]} />
        </Form.Item>
        <Form.Item label="说明" name="description">
          <Input.TextArea placeholder="可选，简述报表用途" maxLength={1000} autoSize={{ minRows: 2, maxRows: 4 }} />
        </Form.Item>
      </Form>
    </Modal>
  );
}
