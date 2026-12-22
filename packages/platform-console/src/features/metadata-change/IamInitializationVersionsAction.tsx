import { useMemo } from 'react';
import { iamInitializationHistorySource } from '../../shared/api/iamInitializationHistoryApi';
import { MetadataVersionsAction } from './MetadataVersionsAction';

export function IamInitializationVersionsAction({ templateId, appId }: { templateId: string; appId: string }) {
  const source = useMemo(() => iamInitializationHistorySource(templateId), [templateId]);
  return <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'IAM_INITIALIZATION_TEMPLATE', resourceKey: templateId, appId }} dataSource={source} />;
}
