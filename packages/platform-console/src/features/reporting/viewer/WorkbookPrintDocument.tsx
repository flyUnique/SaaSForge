import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { formatReportScalar } from './formatReportScalar';
import { reportCellCss } from './reportCellCss';
import { projectSnapshotToWorkbook } from './snapshotWorkbookProjection';

export type WorkbookPrintAnnotation = { text: string; version: string };

/** Receives only a completely loaded snapshot. Deliberately contains no virtual table. */
export function WorkbookPrintDocument({ definition, snapshot, annotation }: {
  definition: ReportWorkbookViewDefinition; snapshot: ReportSnapshotView; annotation?: WorkbookPrintAnnotation;
}) {
  const workbook = projectSnapshotToWorkbook(definition.workbook, snapshot);
  return <main>
    <style>{`@page { size: A4 landscape; margin: 12mm; }
      body { margin: 0; color: #1f2329; font-family: Arial, sans-serif; font-size: 10pt; }
      [data-print-sheet] { break-before: page; } [data-print-sheet]:first-of-type { break-before: auto; }
      table { width: 100%; table-layout: fixed; border-collapse: collapse; }
      td { padding: 4px 6px; overflow-wrap: anywhere; white-space: pre-wrap; }
      tr { break-inside: avoid; } header { margin-bottom: 6px; } h1 { font-size: 12pt; margin: 0 0 3px; }
      .print-note { font-size: 9pt; margin: 5px 0; }
    `}</style>
    {workbook.sheets.map(sheet => <section key={sheet.sheetKey} data-print-sheet={sheet.sheetKey}>
      <header><h1>{sheet.title}</h1><p className="print-note">{definition.title}</p>
        {annotation && <p className="print-note" data-business-state-version={annotation.version}>{annotation.text}</p>}
      </header>
      <table aria-label={sheet.title}>
        <colgroup>{Array.from({ length: sheet.columnCount }, (_, index) => <col key={index} style={{ width: `${100 * (sheet.columnWidths[index] ?? 128) / Array.from({ length: sheet.columnCount }, (_, column) => sheet.columnWidths[column] ?? 128).reduce((sum, width) => sum + width, 0)}%` }} />)}</colgroup>
        <tbody>{sheet.rows.map(row => <tr key={row.key} style={{ height: row.height }}>
          {row.cells.map(cell => {
            const formatted = formatReportScalar(cell.value, cell.style);
            const style = cell.style;
            const edges = { ...style, borderTop: style.borderTop ?? style.border, borderRight: style.borderRight ?? style.border,
              borderBottom: style.borderBottom ?? style.border, borderLeft: style.borderLeft ?? style.border };
            return <td key={cell.cellKey} rowSpan={cell.rowSpan} colSpan={cell.colSpan} style={{
              fontWeight: style.bold ? 'bold' : undefined, fontStyle: style.italic ? 'italic' : undefined,
              textAlign: style.horizontalAlignment?.toLowerCase() as 'left' | 'center' | 'right' | undefined,
              verticalAlign: style.verticalAlignment?.toLowerCase(),
              backgroundColor: ({ NONE: 'transparent', GRAY: '#d9d9d9', BLUE: '#91caff', GREEN: '#b7eb8f', YELLOW: '#fff1b8', RED: '#ffccc7' })[style.fill],
              ...reportCellCss(edges, false), ...(formatted.color ? { color: formatted.color } : {})
            }}>{style.visible === false ? '' : formatted.text}</td>;
          })}
        </tr>)}</tbody>
      </table>
    </section>)}
  </main>;
}
