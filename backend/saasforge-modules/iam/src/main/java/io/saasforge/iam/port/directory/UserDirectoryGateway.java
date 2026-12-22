package io.saasforge.iam.port.directory;

import io.saasforge.iam.core.directory.DirectoryPage;
import io.saasforge.iam.core.directory.DirectorySourceKey;

public interface UserDirectoryGateway {
    DirectoryPage fetchPage(DirectorySourceKey source, int pageNo, int pageSize);
}
