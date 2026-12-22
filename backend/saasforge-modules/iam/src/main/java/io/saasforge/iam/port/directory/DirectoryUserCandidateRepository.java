package io.saasforge.iam.port.directory;
import io.saasforge.iam.port.IamUserSearchPage;
public interface DirectoryUserCandidateRepository {
    IamUserSearchPage pageGlobalActiveInternal(String keyword, long offset, int limit);
}
