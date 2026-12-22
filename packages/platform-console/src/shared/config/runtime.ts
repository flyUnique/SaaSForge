export const apiBasePath = '/api/v1';
export const authClientCode = import.meta.env.VITE_PLATFORM_CONSOLE_AUTH_CLIENT_CODE
  ?? import.meta.env.VITE_AUTH_CLIENT_CODE
  ?? 'platform-admin-web';
