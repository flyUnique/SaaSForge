package io.saasforge.app.iam.persistence;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.MybatisPlusIamUserRepository;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IamUserMaintenancePostgresTest {
    @Test
    void persistsNullCredentialsClearsContactsAndRejectsStaleUpdates() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            var config = new MybatisConfiguration();
            config.addMapper(IamUserMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(config);
            try (var session = factory.getObject().openSession(true)) {
                var repository = new MybatisPlusIamUserRepository(session.getMapper(IamUserMapper.class));
                var now = Instant.parse("2026-10-14T00:00:00Z");
                var creator = MetadataMaintenanceActor.system("test:directory-import");
                var maintainer = MetadataMaintenanceActor.system("test:directory-update");
                var initial = new IamUser(901L, IamUserType.INTERNAL, "directory-test", "test-mobile", "test@example.invalid",
                        null, "Directory employee", IamUserStatus.ACTIVE, false, null, now, now, creator, creator, 0L);
                repository.insert(initial);
                assertThat(repository.findById(901L)).contains(initial);
                var cleared = initial.withProfile(null, null, "Directory employee", maintainer, now.plusSeconds(1));
                assertThat(repository.update(cleared, 0L)).isTrue();
                var loaded = repository.findById(901L).orElseThrow();
                assertThat(loaded.mobile()).isNull();
                assertThat(loaded.email()).isNull();
                assertThat(loaded.passwordHash()).isNull();
                assertThat(loaded.createdBy()).isEqualTo(creator);
                assertThat(loaded.updatedBy()).isEqualTo(maintainer);
                assertThat(loaded.versionNo()).isEqualTo(1L);
                assertThat(repository.update(loaded.withProfile(null, null, "Directory employee", creator, now.plusSeconds(2)), 1L))
                        .isTrue();
                assertThat(repository.findById(901L)).contains(loaded);
                var disabled = loaded.withStatus(IamUserStatus.DISABLED, maintainer, now.plusSeconds(3));
                assertThat(repository.update(disabled, 1L)).isTrue();
                assertThat(repository.update(loaded.withProfile("stale-contact", null, "Stale", creator, now.plusSeconds(4)), 1L))
                        .isFalse();
                assertThat(repository.findById(901L)).contains(disabled);
                assertThat(repository.pageActive("directory-test", 0, 20).items()).isEmpty();
            }
        }
    }
}
