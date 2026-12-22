import { Descriptions } from 'antd';
import { objectValue,longString,textValue,booleanValue } from '../../shared/api/strictValues';
export function RouteObservationJobSummary({result}:{result:unknown}) {
  try { const r=objectValue(result);const policyId=longString(r.policyId),revision=longString(r.revision),sampleCount=longString(r.sampleCount,true),failureCount=longString(r.failureCount,true),outcome=textValue(r.outcome),complete=booleanValue(r.windowComplete);
    return <Descriptions size="small"><Descriptions.Item label="策略">{policyId} · 修订 {revision}</Descriptions.Item><Descriptions.Item label="样本">{sampleCount}</Descriptions.Item><Descriptions.Item label="失败">{failureCount}</Descriptions.Item><Descriptions.Item label="结果">{outcome}{complete?' · 观察完成':''}</Descriptions.Item></Descriptions>;
  } catch {return null;}
}
