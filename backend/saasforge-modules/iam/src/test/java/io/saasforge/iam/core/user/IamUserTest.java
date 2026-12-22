package io.saasforge.iam.core.user;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;

class IamUserTest {

    @Test
    void permitsDirectoryOnlyUserWithoutLocalPassword() {
        var now = Instant.parse("2026-10-14T00:00:00Z");
        assertThatCode(() -> new IamUser(101L, IamUserType.INTERNAL, "directory-test", null, null,
                null, "Directory employee", IamUserStatus.ACTIVE, false, null, now, now,
                MetadataMaintenanceActor.system("test:IamUserTest"),
                MetadataMaintenanceActor.system("test:IamUserTest"),
                0L))
                .doesNotThrowAnyException();
    }
}
