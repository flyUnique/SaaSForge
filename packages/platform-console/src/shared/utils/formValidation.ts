import type { FormInstance, FormProps } from 'antd';

type ValidationFailure = Parameters<NonNullable<FormProps['onFinishFailed']>>[0];

/** Center the field inside its editor without scrolling the list behind it. */
export const editorErrorScroll = {
  focus: true,
  block: 'center',
  scrollMode: 'always',
  boundary: (element: Element) => !element.matches('.ant-modal-body, .ant-drawer-body')
} as const;

export function firstInvalidField(failure: unknown) {
  if (!failure || typeof failure !== 'object' || !('errorFields' in failure)) return;
  const { outOfDate, errorFields } = failure as ValidationFailure;
  return outOfDate ? undefined : errorFields?.[0]?.name;
}

/** For dialogs and wizard steps that validate while their fields remain enabled. */
export async function validateForm<T extends object>(
  form: FormInstance<T>,
  names?: Parameters<FormInstance<T>['validateFields']>[0]
) {
  try {
    return await form.validateFields(names);
  } catch (failure) {
    const name = firstInvalidField(failure);
    if (name) form.scrollToField(name, { focus: true, block: 'center' });
    return undefined;
  }
}
