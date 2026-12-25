import type {
  DingTalkRobotConfiguration,
  DingTalkRobotSelection
} from '../../../packages/platform-console/src/shared/api/notificationApi';
import type { createCredentialsDemo } from './credentials';
import { httpEndpoint, httpsOrigin } from './httpTarget';
import { MockFailure, type Fields } from './runtime';

export type NotificationCredentials = Pick<
  ReturnType<typeof createCredentialsDemo>,
  'requireTenant' | 'signing' | 'bindings'
>;
const type = 'NOTIFICATION_DINGTALK_ROBOT';
const tokenPurpose = 'DINGTALK_ROBOT_ACCESS_TOKEN';
const signingPurpose = 'DINGTALK_ROBOT_HMAC';

export function createRobotBindings({ requireTenant, signing, bindings }: NotificationCredentials) {
  function configure(
    id: string,
    selection: DingTalkRobotSelection,
    previous?: DingTalkRobotConfiguration
  ): DingTalkRobotConfiguration {
    const url = httpEndpoint(selection.endpoint);
    const targetOrigin = httpsOrigin(url);
    if (targetOrigin !== 'https://oapi.dingtalk.com:443' || url.pathname !== '/robot/send')
      throw new MockFailure('请填写钉钉机器人公开地址');
    if (
      previous &&
      previous.endpoint === selection.endpoint &&
      previous.tokenCredentialId === selection.tokenCredentialId &&
      previous.signingCredentialId === selection.signingCredentialId
    )
      return previous;

    // Check both credentials before replacing any binding. An invalid edit must keep the original route intact.
    const token = requireTenant(selection.tokenCredentialId, 'API_KEY');
    const key = selection.signingCredentialId ? signing.requireKey(selection.signingCredentialId, type) : undefined;
    const consumer = { type, id };
    bindings.unbind(previous?.tokenBindingId);
    bindings.unbind(previous?.signingBindingId);
    const bind = (entry: typeof token, purpose: string) =>
      bindings.bind({
        consumer,
        purpose,
        credentialId: entry.id,
        policyGeneration: entry.policyGeneration,
        targetOrigin
      }).id;
    return {
      ...selection,
      tokenBindingId: bind(token, tokenPurpose),
      signingBindingId: key ? bind(key, signingPurpose) : undefined,
      policyRevision: String(Number(previous?.policyRevision ?? 0) + 1)
    };
  }

  function ready(account: Fields) {
    const route = account.dingTalkConfiguration as DingTalkRobotConfiguration | undefined;
    if (!route?.tokenBindingId) return false;
    const active = (purpose: string, bindingId: string) => {
      const binding = bindings.active(type, String(account.id), purpose);
      if (!binding || binding.id !== bindingId) return false;
      const credential =
        purpose === tokenPurpose
          ? requireTenant(binding.credentialId, 'API_KEY')
          : signing.requireKey(binding.credentialId, type);
      return binding.policyGeneration === credential.policyGeneration;
    };
    try {
      return (
        active(tokenPurpose, route.tokenBindingId) &&
        (!route.signingBindingId || active(signingPurpose, route.signingBindingId))
      );
    } catch (error) {
      if (error instanceof MockFailure) return false;
      throw error;
    }
  }
  return { configure, ready };
}
