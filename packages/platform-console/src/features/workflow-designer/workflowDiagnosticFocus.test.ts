import { afterEach, describe, expect, it, vi } from 'vitest';
import { focusWorkflowDiagnosticField } from './workflowDiagnosticFocus';
describe('workflow diagnostic focus', () => {
  afterEach(() => { document.body.replaceChildren(); });
  it('opens collapsed details and focuses the exact field without interpolating selectors', () => {
    document.body.innerHTML = '<div id="inspector"><details><summary>高级</summary><label data-workflow-field="arguments.name"><input /></label></details></div>';
    const root = document.getElementById('inspector')!;
    expect(focusWorkflowDiagnosticField(root, 'config.arguments.name')).toBe(true);
    expect(root.querySelector('details')!.open).toBe(true);
    expect(document.activeElement).toBe(root.querySelector('input'));
  });
  it('resolves nested diagnostics to the nearest editor and safely ignores unknown fields', () => {
    document.body.innerHTML = '<div id="inspector"><label data-workflow-field="inputMapping"><textarea></textarea></label></div>';
    const root = document.getElementById('inspector')!;
    expect(focusWorkflowDiagnosticField(root, 'inputMapping.name.source')).toBe(true);
    expect(document.activeElement).toBe(root.querySelector('textarea'));
    expect(focusWorkflowDiagnosticField(root, '"] button')).toBe(false);
  });
  it('targets the fixed value before its mode, while prioritizing invalid controls', () => {
    document.body.innerHTML = `<section data-workflow-field="arguments.limit">
      <input role="combobox" aria-label="取值方式">
      <input type="hidden" aria-invalid="true">
      <input data-workflow-value aria-label="固定值">
      <textarea disabled aria-invalid="true"></textarea>
    </section>`;
    const mode = document.querySelector('input')!;
    expect(focusWorkflowDiagnosticField(document.body, '/config/arguments/limit')).toBe(true);
    expect(document.activeElement).toBe(document.querySelector('[data-workflow-value]'));
    mode.setAttribute('aria-invalid', 'true');
    expect(focusWorkflowDiagnosticField(document.body, 'arguments.limit')).toBe(true);
    expect(document.activeElement).toBe(mode);
  });
  it('checks the inspector document and allows a retry when the frame takes focus first', () => {
    const frame = document.body.appendChild(document.createElement('iframe'));
    const root = frame.contentDocument!.body;
    root.innerHTML = '<section data-workflow-field="arguments.flag"><input><span data-workflow-value><input role="combobox"></span></section>';
    const field = root.querySelector<HTMLInputElement>('[role="combobox"]')!;
    vi.spyOn(field, 'focus').mockImplementationOnce(() => {});
    expect(focusWorkflowDiagnosticField(root, 'arguments.flag')).toBe(false);
    expect(focusWorkflowDiagnosticField(root, 'arguments.flag')).toBe(true);
    expect(root.ownerDocument.activeElement).toBe(field);
  });
});
