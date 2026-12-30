import { useFormListFocus } from '../../shared/hooks/useFormListFocus';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { Button, Col, Form, Input, Row, Space, Typography } from 'antd';
import { cidPattern, insertCidImage, selectInlineImage } from './emailInlineImageHelpers';
import type { EmailInlineImageFormItem, NotificationFileSelection } from './messageManagementTypes';
import { NotificationFileCodePicker } from './NotificationFileCodePicker';

type Props = {
  target: 'template' | 'account';
  bizId?: string;
  disabled: boolean;
  readOnly?: boolean;
  onPreview?: (index: number, url?: string) => void;
};

export function EmailSignatureImages({ target, bizId, disabled, readOnly, onPreview }: Props) {
  const form = Form.useFormInstance();
  const imageFocus = useFormListFocus();
  const template = target === 'template';
  const list = template ? 'emailSignatureInlineImages' : 'inlineImages';
  const html = template ? 'emailSignatureContentTemplate' : 'htmlTemplate';
  const label = template ? '自定义签名' : ' HTML 签名';

  function insertImage(index: number) {
    const images: EmailInlineImageFormItem[] = form.getFieldValue(list) ?? [];
    const image = images[index];
    if (!image?.fileCode && !(template && image?.pendingFile)) {
      void form.validateFields([[list, index]]).catch(() => form.scrollToField([list, index], { focus: true }));
      return;
    }
    const { cid } = selectInlineImage(images, index, image);
    if (!cid) return;
    form.setFieldValue([list, index, 'cid'], cid);
    const filename = image.file?.originalFilename ?? image.pendingFile?.name ?? image.fileCode;
    form.setFieldValue(html, insertCidImage(form.getFieldValue(html), cid, filename));
  }

  return (
    <Form.Item label="签名图片" extra='HTML 签名中用 <img src="cid:signature-logo"> 引用；最多 5 张'>
      <Form.List name={list}>
        {(fields, { add, remove }) => (
          <Space direction="vertical" size={12} style={{ width: '100%' }}>
            {fields.length === 0 ? <Typography.Text type="secondary">暂无签名图片</Typography.Text> : null}
            {fields.map((field, index) => (
              <div
                key={field.key}
                style={{
                  border: '1px solid #f0f0f0',
                  borderRadius: 8,
                  padding: 12
                }}
              >
                <Row gutter={12} align="top">
                  <Col span={21} ref={imageFocus.bind(index)}>
                    <Typography.Text strong>签名图片 {index + 1}</Typography.Text>
                    <Form.Item
                      name={[field.name]}
                      getValueFromEvent={(selection: NotificationFileSelection) =>
                        selectInlineImage(form.getFieldValue(list), field.name, selection)
                      }
                      rules={[
                        {
                          validator: async (_, value?: EmailInlineImageFormItem) => {
                            if (!value?.fileCode?.trim() && !(template && value?.pendingFile))
                              throw new Error('请选择签名图片或输入文件编码');
                          }
                        }
                      ]}
                      style={{ marginBottom: 0 }}
                    >
                      <NotificationFileCodePicker
                        disabled={disabled}
                        bizType={template ? 'message_template' : 'message_channel_account'}
                        bizId={bizId}
                        bizRole="email_signature_image"
                        filePurpose="notification_email_attachment"
                        accept="image/png,image/jpeg,image/gif,image/webp"
                        uploadLabel="上传签名图片"
                        selectLabel="选择已有图片"
                        manualLabel={`签名图片 ${index + 1} 文件编码`}
                        uploadDisabledReason={
                          template ? '新建模板保存后才能选择已有图片' : '邮件通道账号加载完成后才能选择已有图片'
                        }
                        previewSlot={onPreview ? { index: field.name, update: onPreview } : undefined}
                        previewImage
                      />
                    </Form.Item>
                    <Space style={{ marginTop: 8 }} wrap>
                      <Button
                        size="small"
                        type="dashed"
                        icon={<PlusOutlined />}
                        aria-label={`插入签名图片 ${index + 1} 到${label}`}
                        onClick={() => insertImage(field.name)}
                      >
                        插入到{label}
                      </Button>
                      <details>
                        <summary>高级 CID</summary>
                        <Form.Item
                          label="CID（自动生成，可调整）"
                          name={[field.name, 'cid']}
                          dependencies={[
                            [list, field.name],
                            ...fields.slice(0, index).map((previous) => [list, previous.name, 'cid'])
                          ]}
                          rules={[
                            { required: true, whitespace: true, message: '请填写 CID' },
                            {
                              pattern: cidPattern,
                              message: 'CID 只能包含字母、数字、点、下划线和短横线，最多 80 位'
                            },
                            {
                              validator: async (_, value?: string) => {
                                const images: EmailInlineImageFormItem[] = form.getFieldValue(list) ?? [];
                                if (value && images.slice(0, index).some((item) => item?.cid === value)) {
                                  throw new Error('签名图片 CID 不能重复');
                                }
                              }
                            }
                          ]}
                          style={{ marginTop: 8, marginBottom: 0 }}
                        >
                          <Input aria-label={`签名图片 ${index + 1} CID`} placeholder="signature-logo" />
                        </Form.Item>
                      </details>
                    </Space>
                  </Col>
                  <Col span={3}>
                    <Button
                      danger
                      icon={<DeleteOutlined />}
                      aria-label={`删除签名图片 ${index + 1}`}
                      onClick={() => {
                        imageFocus.removing(index, fields.length);
                        remove(field.name);
                      }}
                    />
                  </Col>
                </Row>
              </div>
            ))}
            {!readOnly && (
              <Button
                ref={imageFocus.bind('add')}
                icon={<PlusOutlined aria-hidden />}
                disabled={disabled || fields.length >= 5}
                onClick={() => {
                  imageFocus.adding(fields.length);
                  add({});
                }}
              >
                新增签名图片
              </Button>
            )}
          </Space>
        )}
      </Form.List>
    </Form.Item>
  );
}
