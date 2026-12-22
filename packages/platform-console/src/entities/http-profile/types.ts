export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
export type HttpAuthType = 'NONE' | 'BASIC' | 'BEARER' | 'API_KEY' | 'OAUTH2_CLIENT_CREDENTIALS' | 'OAUTH2_AUTHORIZATION_CODE' | 'HTTP_MESSAGE_SIGNATURE' | 'AWS_SIGV4';
export type HttpProfileStatus = 'ACTIVE' | 'DISABLED';
export type HttpEndpointProfile = {
  id: string; profileCode: string; profileName: string; baseUrl: string;
  allowedPathPatterns: string[]; allowedMethods: HttpMethod[]; allowedHeaderNames: string[];
  allowPrivateNetwork: boolean; authType: HttpAuthType; enabled: boolean;
  credentialId?:string; tlsCredentialId?:string; oauthConnectionId?:string; scopes?:string[]; audience?:string; authOptions?:HttpAuthOptions; timeoutSeconds: number; versionNo: string;
  createdAt?: string; updatedAt?: string; createdBy?: string; updatedBy?: string;
};
export type HttpProfilePayload = {
  profileCode: string; profileName: string; baseUrl: string;
  allowedPathPatterns: string[]; allowedMethods: HttpMethod[]; allowedHeaderNames: string[];
  allowPrivateNetwork: boolean; authType: HttpAuthType; credentialId?:string; tlsCredentialId?:string; oauthConnectionId?:string; scopes?:string[]; audience?:string; authOptions?:HttpAuthOptions; timeoutSeconds: number;
};

export type HttpAuthOptions={apiKeyHeader?:string;signingKeyId?:string;signedComponents?:string[];awsRegion?:string;awsService?:string};
