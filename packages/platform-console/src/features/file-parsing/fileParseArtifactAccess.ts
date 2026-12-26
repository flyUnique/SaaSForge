import { createContext } from 'react';
import type { FileParseArtifactPreviewUrl } from '../../shared/api/fileParsingApi';

/** Hosts can resolve an already validated preview grant to a session-owned media source. */
export const FileParseArtifactAccess = createContext<(grant: FileParseArtifactPreviewUrl) => string>(grant => grant.url);
