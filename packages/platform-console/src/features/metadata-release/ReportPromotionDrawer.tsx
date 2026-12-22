import type { ReportDefinitionSummary } from '../../entities/reporting/definitionTypes';
import type { PromotionReceipt } from '../../shared/api/metadataReleaseApi';
import { ReleasePromotionWizard } from './ReleasePromotionWizard';

export function ReportPromotionDrawer({
  open, report, onClose, onPushed
}: {
  open: boolean;
  report?: ReportDefinitionSummary;
  onClose: () => void;
  onPushed?: (receipt: PromotionReceipt) => void;
}) {
  return <ReleasePromotionWizard
    open={open}
    initialSelection={report ? {
      resourceType: 'REPORT_VERSION',
      resourceCode: report.code,
      versionId: report.currentPublishedVersionId ?? ''
    } : undefined}
    onClose={onClose}
    onPushed={onPushed}
  />;
}
