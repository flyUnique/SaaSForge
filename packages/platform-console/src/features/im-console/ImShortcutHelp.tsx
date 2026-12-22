import { useState } from 'react';
import { Button, Popover } from 'antd';
import { QuestionCircleOutlined } from '@ant-design/icons';

export function ImShortcutHelp() {
  const [open, setOpen] = useState(false);
  return <Popover title="会话快捷键" trigger="click" open={open} onOpenChange={setOpen} content={<dl className="im-shortcuts">
    <dt><kbd>Ctrl / ⌘</kbd> + <kbd>Enter</kbd></dt><dd>发送消息</dd>
    <dt><kbd>Enter</kbd></dt><dd>输入框内换行</dd>
    <dt><kbd>Alt</kbd> + <kbd>M</kbd></dt><dd>会话区内聚焦消息输入框</dd>
    <dt><kbd>↑</kbd> / <kbd>↓</kbd></dt><dd>列表聚焦时切换会话</dd>
    <dt><kbd>Home</kbd> / <kbd>End</kbd></dt><dd>列表首个 / 末个已加载会话</dd>
    <dt><kbd>Esc</kbd></dt><dd>关闭会话详情或此说明</dd>
  </dl>}>
    <Button type="text" icon={<QuestionCircleOutlined aria-hidden="true" />} aria-label="快捷键说明" aria-expanded={open} title="快捷键说明" onKeyDown={event => {
      if (event.key === 'Escape' && open) { event.preventDefault(); event.stopPropagation(); setOpen(false); }
    }} />
  </Popover>;
}
