import { useLayoutEffect, useRef, useState } from 'react';
import { createPortal, flushSync } from 'react-dom';

import { Cascader, IconButton } from '@coze-arch/coze-design';
import { IconCozCross } from '@coze-arch/coze-design/icons';
import { useService, WorkflowSelectService } from '@flowgram-adapter/free-layout-editor';

import { PanelWrap } from '@/components/float-layout';
import { ResizableSidePanel } from '@/components/resizable-side-panel';
import { useSidePanelWidth } from '@/components/resizable-side-panel/use-side-panel-width';
import { useFloatLayoutService } from '@/hooks';
import { FormCard, type ContentRef } from '@/form-extensions/components/form-card';

export const EDGE_PROPERTIES_PANEL = 'saasforge-edge-properties';

type PropertySection = {
  element: HTMLElement;
  title: string;
  description?: string;
  defaultExpand: boolean;
  id: string;
  setContent: (element: HTMLElement | null) => void;
};

type ReferenceOption = {
  label: string;
  value: string;
  disabled?: boolean;
  children?: ReferenceOption[];
};

type PropertyReference = {
  id: string;
  element: HTMLElement;
  label: string;
  value?: string[];
  options: ReferenceOption[];
  placeholder: string;
  disabled: boolean;
  invalid: boolean;
  onChange: (value: string[]) => void;
};

export function SaaSForgePropertiesSlot({ identity }: { identity: string }) {
  const slot = useRef<HTMLDivElement>(null);
  const [sections, setSections] = useState<PropertySection[]>([]);
  const [references, setReferences] = useState<PropertyReference[]>([]);
  useLayoutEffect(() => {
    const element = slot.current!;
    const owner = element.ownerDocument;
    const register = (event: Event) => {
      const section = (event as CustomEvent<PropertySection>).detail;
      setSections(current => [...current.filter(item => item.element !== section.element), section]);
    };
    const unregister = (event: Event) => {
      const target = (event as CustomEvent<HTMLElement>).detail;
      setSections(current => current.filter(item => item.element !== target));
    };
    const updateReference = (event: Event) => {
      const reference = (event as CustomEvent<PropertyReference>).detail;
      setReferences(current => [...current.filter(item => item.element !== reference.element), reference]);
    };
    const removeReference = (event: Event) => {
      const target = (event as CustomEvent<HTMLElement>).detail;
      setReferences(current => current.filter(item => item.element !== target));
    };
    element.addEventListener('saasforge:property-section', register);
    element.addEventListener('saasforge:property-section-closed', unregister);
    element.addEventListener('saasforge:property-reference', updateReference);
    element.addEventListener('saasforge:property-reference-closed', removeReference);
    owner.dispatchEvent(new CustomEvent('saasforge:properties-slot', { detail: element }));
    return () => {
      element.removeEventListener('saasforge:property-section', register);
      element.removeEventListener('saasforge:property-section-closed', unregister);
      element.removeEventListener('saasforge:property-reference', updateReference);
      element.removeEventListener('saasforge:property-reference-closed', removeReference);
      owner.dispatchEvent(new CustomEvent('saasforge:properties-slot-closed', { detail: element }));
    };
  }, []);
  return <>
    <div id="saasforge-workflow-properties" ref={slot} data-saasforge-selection={identity}
      data-saasforge-native-sections={identity.startsWith('["node",') ? 'true' : undefined} />
    {sections.map(section => createPortal(<SaaSForgePropertyCard {...section} />, section.element, section.id))}
    {references.map(reference => createPortal(
      <Cascader
        size="small"
        aria-label={reference.label}
        aria-invalid={reference.invalid}
        disabled={reference.disabled}
        hasError={reference.invalid}
        value={reference.value ?? []}
        treeData={reference.options}
        filterTreeNode
        showNext="hover"
        showClear={false}
        motion={false}
        placeholder={reference.placeholder}
        emptyContent="暂无可引用字段"
        dropdownClassName="saasforge-property-reference-options"
        style={{ width: '100%' }}
        onChange={value => {
          if (Array.isArray(value) && value.every(item => typeof item === 'string')) {
            reference.onChange(value as string[]);
          }
        }}
      />, reference.element, reference.id,
    ))}
  </>;
}

function SaaSForgePropertyCard({ element, id, title, description, defaultExpand, setContent }: PropertySection) {
  const card = useRef<ContentRef>(null);
  useLayoutEffect(() => {
    const expand = () => flushSync(() => card.current?.setOpen?.(true));
    element.addEventListener('saasforge:expand-property-section', expand);
    return () => element.removeEventListener('saasforge:expand-property-section', expand);
  }, [element]);
  return (
    <FormCard
      header={<h4 className="m-0 text-sm font-medium">{title}</h4>}
      tooltip={description}
      defaultExpand={defaultExpand}
      disableFeedback
      onRef={card}
      testId={id}
      className="saasforge-native-property-card"
      motion={!window.matchMedia('(prefers-reduced-motion: reduce)').matches}
    >
      <div ref={setContent} />
    </FormCard>
  );
}

export function SaaSForgeEdgeProperties({ identity }: { identity: string }) {
  const layout = useFloatLayoutService();
  const selection = useService(WorkflowSelectService);
  const { width } = useSidePanelWidth();
  return (
    <PanelWrap layout="vertical">
      <ResizableSidePanel>
        <section aria-label="连线属性" className="coz-bg-plus coz-stroke-primary h-full overflow-auto rounded-lg border border-solid" style={{ width }}>
          <header className="coz-bg-plus coz-stroke-primary sticky top-0 z-10 flex items-center justify-between border-0 border-b border-solid px-3 py-2">
            <span className="text-sm font-semibold">连线</span>
            <IconButton aria-label="关闭连线属性" color="secondary" icon={<IconCozCross />} onClick={() => {
              selection.clear();
              layout.close('right');
            }} />
          </header>
          <SaaSForgePropertiesSlot key={identity} identity={identity} />
        </section>
      </ResizableSidePanel>
    </PanelWrap>
  );
}
