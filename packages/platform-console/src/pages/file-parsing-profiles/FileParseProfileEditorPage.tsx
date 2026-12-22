import { useParams } from 'react-router-dom';
import { FileParseProfileManager } from '../../features/file-parsing/profile-editor/FileParseProfileManager';

export function FileParseProfileEditorPage() {
  const { profileId } = useParams();
  return <FileParseProfileManager mode="editor" profileId={profileId} />;
}
