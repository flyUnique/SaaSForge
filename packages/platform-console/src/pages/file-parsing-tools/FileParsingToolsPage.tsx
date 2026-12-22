import { useAuth } from '../../features/auth/AuthProvider';
import { FileParseToolCatalog } from '../../features/file-parsing/tool-catalog/FileParseToolCatalog';

export function FileParsingToolsPage() {
  const auth = useAuth();
  const owner = JSON.stringify([auth.sessionVersion, auth.me?.app, auth.me?.tenant, auth.me?.principal, [...auth.permissionsSet].sort(), [...auth.rolesSet].sort()]);
  return <FileParseToolCatalog key={owner} identity={owner} />;
}
