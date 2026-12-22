import { useSearchParams } from 'react-router-dom';
import { goldenProfileEntryKeys, parseGoldenProfileEntry } from '../../features/file-parsing/golden/goldenProfileEntry';
import { GoldenWorkbench } from '../../features/file-parsing/golden/GoldenWorkbench';
import { FileParseDiagnostics } from '../../features/file-parsing/diagnostics/FileParseDiagnostics';
import { DiagnosticTimeline } from '../../features/file-parsing/diagnostics/DiagnosticTimeline';

export function FileParsingGoldenPage() {
  const [params, setParams] = useSearchParams();
  return <GoldenWorkbench
    profileEntry={parseGoldenProfileEntry(params)}
    onClearProfileEntry={() => { const next = new URLSearchParams(params); goldenProfileEntryKeys.forEach(key => next.delete(key)); setParams(next); }}
    renderDiagnostics={(selection, controls) => <><FileParseDiagnostics target={{ kind: 'DEBUG', ...selection }} onForbidden={controls.onForbidden} /><DiagnosticTimeline target={{ kind: 'DEBUG', runId: selection.runId, runCaseId: selection.runCaseId }} onForbidden={controls.onForbidden} /></>}
    renderProductionDiagnostics={(selection, controls) => <FileParseDiagnostics target={{ kind: 'PRODUCTION', ...selection }} onForbidden={controls.onForbidden} />}
    renderProductionTimeline={(requestId, controls) => <DiagnosticTimeline target={{ kind: 'PRODUCTION', requestId }} onForbidden={controls.onForbidden} />}
  />;
}
