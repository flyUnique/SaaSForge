import { useMemo } from 'react';
import {
  listMessageTemplates,
  listRecipientLookups,
  listRecipientStrategies,
  listTriggerDefinitions
} from '../../shared/api/notificationApi';
import type {
  MessageChannel,
  NotificationMetadataOwnerScope,
  RecipientLookupDefinition,
  RecipientStrategyDefinition
} from '../../shared/api/notificationApi';
import { MAX_PAGE_SIZE } from '../../shared/api/pageTypes';
import { optionId, usePagedOptions } from '../../shared/hooks/usePagedOptions';
import { triggerSelectionValue } from './notificationCompositionModel';
import type { NotificationCatalogKey, NotificationCatalogState } from './notificationCompositionModel';

function singlePage<T>(read: (query: undefined, signal: AbortSignal) => Promise<T[]>) {
  return async (_page: number, signal: AbortSignal) => ({
    items: await read(undefined, signal), hasNext: false
  });
}

const loadTriggers = singlePage(listTriggerDefinitions);
const loadStrategies = singlePage(listRecipientStrategies);
const loadLookups = singlePage(listRecipientLookups);
const lookupKey = (item: RecipientLookupDefinition) => item.lookupKey;
const strategyKey = (item: RecipientStrategyDefinition) => item.strategyType;

function published(ownerScope: NotificationMetadataOwnerScope) {
  return (pageNo: number, signal: AbortSignal) =>
    listMessageTemplates({ ownerScope, pageNo, pageSize: MAX_PAGE_SIZE, status: 'PUBLISHED' }, signal);
}

const loadTenantTemplates = published('TENANT');

/** Each visible editor owns just the reads it consumes. Only tenant rules may combine both owners. */
export function useNotificationCatalogs({ triggers, scope }: {
  triggers: boolean;
  scope?: NotificationMetadataOwnerScope;
}) {
  const definitions = usePagedOptions(triggers ? loadTriggers : undefined, triggerSelectionValue);
  const strategies = usePagedOptions(scope && loadStrategies, strategyKey);
  const lookups = usePagedOptions(scope && loadLookups, lookupKey);
  const loadAppTemplates = useMemo(() => scope && published('APP'), [scope]);
  const app = usePagedOptions(loadAppTemplates, optionId);
  const tenant = usePagedOptions(scope === 'TENANT' ? loadTenantTemplates : undefined, optionId);

  const publishedTemplateOptions = useMemo(() => {
    const choices = new Map<string, { label: string; value: string; channels: MessageChannel[] }>();
    for (const item of [...app.items, ...tenant.items]) {
      const previous = choices.get(item.templateCode);
      choices.set(item.templateCode, {
        label: `${item.templateName} (${item.templateCode})`,
        value: item.templateCode,
        channels: [...new Set([...(previous?.channels ?? []), ...item.channels])]
      });
    }
    return [...choices.values()];
  }, [app.items, tenant.items]);

  const errors: NotificationCatalogKey[] = [];
  if (definitions.retry) errors.push('triggers');
  if (lookups.retry) errors.push('lookups');
  if (strategies.retry) errors.push('strategies');
  const compositionCatalog: NotificationCatalogState = {
    errors,
    loading: definitions.loading || strategies.loading || lookups.loading,
    retry() {
      definitions.retry?.();
      strategies.retry?.();
      lookups.retry?.();
    },
    templates: {
      loading: app.loading || tenant.loading,
      retry: app.retry || tenant.retry ? () => { app.retry?.(); tenant.retry?.(); } : undefined,
      loadMore: app.loadMore || tenant.loadMore ? () => { app.loadMore?.(); tenant.loadMore?.(); } : undefined
    }
  };

  return {
    triggerDefinitions: definitions.items,
    triggerCatalog: { loading: definitions.loading, retry: definitions.retry },
    recipientStrategies: strategies.items,
    recipientLookups: lookups.items,
    publishedTemplateOptions,
    compositionCatalog
  };
}
