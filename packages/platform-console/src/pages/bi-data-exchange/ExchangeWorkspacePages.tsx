import { useParams } from 'react-router-dom';
import { ExchangeResourceWorkspace } from '../../features/bi/data-exchange/ExchangeResourceWorkspace';

export function ExchangeDataSourceWorkspacePage() { const { dataSourceId = '' } = useParams(); return <ExchangeResourceWorkspace kind="source" id={dataSourceId} />; }
export function ExchangeQueryWorkspacePage() { const { queryId = '' } = useParams(); return <ExchangeResourceWorkspace kind="query" id={queryId} />; }
export function ExchangeTemplateWorkspacePage() { const { templateId = '' } = useParams(); return <ExchangeResourceWorkspace kind="template" id={templateId} />; }
