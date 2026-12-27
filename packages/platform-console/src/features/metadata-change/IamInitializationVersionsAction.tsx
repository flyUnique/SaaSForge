import { useMemo } from 'react';
import { iamInitializationHistorySource } from '../../shared/api/iamInitializationHistoryApi';
import { MetadataVersionsAction } from './MetadataVersionsAction';

export function IamInitializationVersionsAction({ templateId, appId, onPublished }: {
  templateId: string;
  appId: string;
  onPublished: () => void;
}) {
  const source = useMemo(() => iamInitializationHistorySource(templateId), [templateId]);
  return <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'IAM_INITIALIZATION_TEMPLATE', resourceKey: templateId, appId }} dataSource={source} onPublished={onPublished} />;
}
