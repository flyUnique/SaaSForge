package io.saasforge.iam.port;

public interface IamAccessInvalidationPort {

    void invalidateRole(Long tenantId, Long roleId);

    void invalidateUser(Long tenantId, Long userId);

    /** Direct repository reads retain no permission cache to invalidate. */
    static IamAccessInvalidationPort uncached() {
        return new IamAccessInvalidationPort() {
            @Override
            public void invalidateRole(Long tenantId, Long roleId) {
            }

            @Override
            public void invalidateUser(Long tenantId, Long userId) {
            }
        };
    }
}
