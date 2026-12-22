package io.saasforge.file.port;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;

/** Domain reference and lifecycle protection, independent of caller access permissions. */
public interface FileMutationGuard {
    /** Reference-only release keeps existing guards conservative; owners may identify narrower required bindings. */
    default void requireUnbind(FileAsset asset, FileBinding binding) {
        requireMutable(asset,binding,FileAccessAction.DELETE);
    }
    void requireMutable(FileAsset asset, FileBinding binding, FileAccessAction action);
}
