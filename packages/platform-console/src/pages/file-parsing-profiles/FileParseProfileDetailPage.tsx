import { useParams } from 'react-router-dom';
import { FileParseProfileManager } from '../../features/file-parsing/profile-editor/FileParseProfileManager';

export function FileParseProfileDetailPage() {
  const { profileId } = useParams();
  return <FileParseProfileManager mode="detail" profileId={profileId} />;
}
