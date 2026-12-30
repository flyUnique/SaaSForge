import { formGroupLabel } from './formGroupLabel';

export const choiceGroupLabel = formGroupLabel(field => {
  const group = field.querySelector('[role="radiogroup"], [role="group"]');
  return group?.querySelector<HTMLInputElement>('input:enabled:checked')
    ?? group?.querySelector<HTMLInputElement>('input:enabled');
});
