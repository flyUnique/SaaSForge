package io.saasforge.credential.adapter.persistence;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.autoconfigure.CredentialPersistenceAutoConfiguration;
import io.saasforge.credential.autoconfigure.CredentialRuntimeAutoConfiguration;
import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialActionType;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialRepositoryPostgresTest {
    @Test
    void persistsScopedAggregatesAndPreservesActualSystemCreationThroughHumanMaintenance() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).locations("classpath:saasforge-test-schema").load();
            var pending = flyway.info().pending();
            assertThat(pending).isNotEmpty();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending.length);
            assertThat(flyway.info().pending()).isEmpty();
            PlatformSchemaFixture.seedScope(source, 1L, 1L);
            PlatformSchemaFixture.seedScope(source, 2L, 1L);
            PlatformSchemaFixture.seedScope(source, 1L, 2L);
            var jdbc = new JdbcTemplate(source);
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.setEnvironment(new Environment("credential-test", new SpringManagedTransactionFactory(), source));
            var pagination = new MybatisPlusInterceptor();
            pagination.addInnerInterceptor(new PaginationInnerInterceptor(com.baomidou.mybatisplus.annotation.DbType.POSTGRE_SQL));
            configuration.addInterceptor(pagination);
            configuration.addMapper(CredentialRecordMapper.class);
            configuration.addMapper(CredentialVersionMapper.class);
            configuration.addMapper(CredentialSecretMapper.class);
            configuration.addMapper(CredentialActionMapper.class);
            var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
            var repository = new MybatisCredentialRepository(sql.getMapper(CredentialRecordMapper.class),
                    sql.getMapper(CredentialVersionMapper.class), sql.getMapper(CredentialSecretMapper.class),
                    sql.getMapper(CredentialActionMapper.class),new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(new org.springframework.jdbc.core.JdbcTemplate(source)));
            var transactions = new SpringCredentialUnitOfWork(new DataSourceTransactionManager(source));
            var cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
            var codec = new CredentialMaterialCodec(new JsonMapper());
            var ids = new AtomicLong(5000);
            var service = new CredentialManagementService(repository, cipher, codec, transactions, ids::incrementAndGet,
                    Clock.systemUTC(), new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(Clock.systemUTC())));
            var scope = new CredentialScope(1L, 1L);
            var first = service.create(CredentialTestContexts.user(scope), command(scope));
            assertThatThrownBy(() -> jdbc.update("update credential set updated_by_id=null where id=?", first.id()))
                    .isInstanceOf(DataAccessException.class);
            var duplicateCode = copy(first, 7000L, first.code());
            assertThatThrownBy(() -> insertFixture(repository, transactions, cipher, codec, duplicateCode, 7001L))
                    .hasMessageContaining("CREDENTIAL_CODE_EXISTS");
            assertThat(repository.find(scope, 7000L)).isEmpty();
            var duplicateId = copy(first, first.id(), "different-code");
            assertThatThrownBy(() -> insertFixture(repository, transactions, cipher, codec, duplicateId, 7101L))
                    .isInstanceOf(DuplicateKeyException.class);
            var failingChild = copy(first, 8000L, "rollback-child");
            assertThatThrownBy(() -> insertFixture(repository, transactions, cipher, codec, failingChild,
                    repository.versions(scope, first.id()).getFirst().id())).isInstanceOf(DuplicateKeyException.class);
            assertThat(repository.find(scope, 8000L)).isEmpty();
            var staleUpdate = first.rename("Should not save", first.updatedBy(), first.updatedAt());
            assertThat(transactions.required(() -> repository.update(staleUpdate, 999L, new CredentialAction(
                    8100L, scope, first.id(), CredentialActionType.RENAME, 1L, 1L, first.updatedBy(), first.updatedAt()))))
                    .isFalse();
            assertThat(repository.find(scope, first.id()).orElseThrow().name()).isEqualTo("API key");
            assertThat(repository.actions(scope, first.id())).hasSize(1);
            var expiring = service.create(CredentialTestContexts.user(scope), new CreateCredentialCommand(scope,
                    "expiring-key", "Expiring key", new CredentialMaterial.ApiKey("old-key"), Instant.now().plusSeconds(3600)));
            service.rotate(CredentialTestContexts.user(scope), new RotateCredentialCommand(scope, expiring.id(),
                    expiring.versionNo(), new CredentialMaterial.ApiKey("replacement-key"), null));
            assertThat(repository.find(scope, expiring.id()).orElseThrow().expiresAt()).isNull();
            var secondScope = new CredentialScope(2L, 1L);
            var thirdScope = new CredentialScope(1L, 2L);
            service.create(CredentialTestContexts.user(secondScope), command(secondScope));
            service.create(CredentialTestContexts.user(thirdScope), command(thirdScope));
            assertThat(repository.find(secondScope, first.id())).isEmpty();
            assertThat(repository.secret(thirdScope, first.id(), 1L)).isEmpty();
            assertThat(repository.page(new CredentialQuery(scope, null, null, "same", 1, 20)).items()).hasSize(1);
            assertThatThrownBy(() -> service.rotate(CredentialTestContexts.user(scope),
                    new RotateCredentialCommand(scope, first.id(), 99L, new CredentialMaterial.ApiKey("wrong"), null)))
                    .hasMessageContaining("CREDENTIAL_CONFLICT");
            assertThat(repository.versions(scope, first.id())).hasSize(1);
            var appOne = CredentialScope.app(1L);
            var appTwo = CredentialScope.app(2L);
            var platform = CredentialScope.global();
            var appPermissions = Set.of("credential:app-record:*");
            service.create(CredentialTestContexts.admin(1L, false, appPermissions), command(appOne));
            service.create(CredentialTestContexts.admin(2L, false, appPermissions), command(appTwo));
            service.create(CredentialTestContexts.admin(1L, true, Set.of()), command(platform));
            var owners = List.of(scope, thirdScope, appOne, appTwo, platform);
            var ownerRecords = owners.stream().map(owner -> repository.findByCode(owner, first.code()).orElseThrow()).toList();
            assertThat(ownerRecords).extracting(CredentialRecord::id).doesNotHaveDuplicates();
            for (var owner : owners) {
                var owned = repository.findByCode(owner, first.code()).orElseThrow();
                assertThat(repository.page(new CredentialQuery(owner, null, null, "same", 1, 20)).items())
                        .containsExactly(owned);
                assertThat(transactions.required(() -> repository.findForUpdate(owner, owned.id()))).contains(owned);
                assertThat(repository.versions(owner, owned.id())).hasSize(1);
                assertThat(repository.secret(owner, owned.id(), 1L)).isPresent();
                assertThat(repository.actions(owner, owned.id())).singleElement()
                        .satisfies(action -> assertThat(action.actor().id()).isEqualTo(101L));
                var duplicate = copy(owned, ids.incrementAndGet(), owned.code());
                long duplicateVersionId = ids.addAndGet(3);
                assertThatThrownBy(() -> insertFixture(repository, transactions, cipher, codec, duplicate, duplicateVersionId))
                        .hasMessageContaining("CREDENTIAL_CODE_EXISTS");
                for (var alien : ownerRecords) {
                    if (owner.equals(alien.scope())) continue;
                    var wrongOwnerUpdate = new CredentialRecord(alien.id(), owner, alien.code(), "Wrong owner", alien.kind(),
                            alien.status(), alien.currentVersion(), alien.policyGeneration(), alien.versionNo() + 1,
                            alien.expiresAt(), alien.createdBy(), alien.createdAt(), alien.updatedBy(), alien.updatedAt());
                    assertThat(transactions.required(() -> repository.findForUpdate(owner, alien.id()))).isEmpty();
                    assertThat(transactions.required(() -> repository.update(wrongOwnerUpdate, alien.versionNo(),
                            new CredentialAction(ids.incrementAndGet(), owner, alien.id(), CredentialActionType.RENAME,
                                    1L, 1L, alien.updatedBy(), alien.updatedAt())))).isFalse();
                    assertThat(repository.find(alien.scope(), alien.id())).contains(alien);
                    assertThat(repository.version(owner, alien.id(), 1L)).isEmpty();
                    assertThat(repository.secret(owner, alien.id(), 1L)).isEmpty();
                    assertThat(repository.actions(owner, alien.id())).isEmpty();
                }
            }
            var now = Instant.now();
            var system = MetadataMaintenanceActor.system("credential-upgrade:test-41");
            var imported = new CredentialRecord(6000L, scope, "imported", "Imported", CredentialKind.API_KEY,
                    CredentialStatus.ACTIVE, 4L, 1L, 0L, null, system, now, system, now);
            transactions.required(() -> {
                repository.insert(imported, new CredentialVersion(6001L, scope, 6000L, 4L, CredentialKind.API_KEY,
                        null, system, now, new io.saasforge.credential.core.model.CredentialMaterialFacts(CredentialKind.API_KEY, null, null, null, null)), new CredentialSecret(6002L, scope, 6000L, 6001L, 4L,
                        cipher.encrypt(scope, 6000L, 4L, "API_KEY", CredentialPurpose.LONG_TERM,
                                codec.encode(new CredentialMaterial.ApiKey("imported-secret"))), 0, null),
                        new CredentialAction(6003L, scope, 6000L, CredentialActionType.IMPORT, null, 4L, system, now));
                return null;
            });
            service.rename(CredentialTestContexts.user(scope), scope, 6000L, 0L, "Human maintained");
            var reread = repository.find(scope, 6000L).orElseThrow();
            assertThat(reread.createdBy()).isEqualTo(system);
            assertThatThrownBy(() -> jdbc.update("update credential set created_execution_reference=null where id=6000"))
                    .isInstanceOf(DataAccessException.class);
            assertThat(reread.updatedBy().id()).isEqualTo(101L);
            assertThat(reread.updatedBy().executionReference()).isNull();
            assertThat(jdbc.queryForObject("select updated_execution_reference from credential where id=6000", String.class))
                    .isNull();
            assertThatThrownBy(() -> jdbc.update("update credential_action set action_type='RENAME' where id=6003"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("update credential_version set material_version=5 where id=6001"))
                    .isInstanceOf(DataAccessException.class);
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='public' and table_name in "
                    + "('credential','credential_version','credential_secret','credential_action','credential_binding',"
                    + "'credential_use_log','oauth_client_registration','oauth_authorization_attempt','oauth_connection',"
                    + "'oauth_refresh_grant','oauth_token_set','oauth_token_operation','credential_import_entry','credential_key_retirement')", Integer.class))
                    .isEqualTo(14);
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                            CredentialPersistenceAutoConfiguration.class, CredentialRuntimeAutoConfiguration.class))
                    .withBean(javax.sql.DataSource.class, () -> source)
                    .withBean(SqlSessionFactory.class, sql::getSqlSessionFactory)
                    .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                    .withBean(ObjectMapper.class, JsonMapper::new)
                    .withPropertyValues("saasforge.credential.keyring.active-version=v1",
                            "saasforge.credential.keyring.keys.v1=" + Base64.getEncoder().encodeToString(new byte[32]))
                    .run(context -> {
                        assertThat(context).hasNotFailed().hasSingleBean(CredentialRepository.class)
                                .hasSingleBean(CredentialManagementService.class).hasSingleBean(CredentialRecordMapper.class);
                        var created = context.getBean(CredentialManagementService.class).create(
                                CredentialTestContexts.user(scope), new CreateCredentialCommand(scope, "from-context",
                                        "Context credential", new CredentialMaterial.ApiKey("context-secret"), null));
                        assertThat(repository.find(scope, created.id())).isPresent();
                    });
        }
    }

    private static CreateCredentialCommand command(CredentialScope scope) {
        return new CreateCredentialCommand(scope, "same", "API key", new CredentialMaterial.ApiKey("fixture-key"), null);
    }

    private static CredentialRecord copy(CredentialRecord source, Long id, String code) {
        return new CredentialRecord(id, source.scope(), code, source.name(), source.kind(), source.status(),
                source.currentVersion(), source.policyGeneration(), source.versionNo(), source.expiresAt(),
                source.createdBy(), source.createdAt(), source.updatedBy(), source.updatedAt());
    }

    private static void insertFixture(MybatisCredentialRepository repository, SpringCredentialUnitOfWork transactions,
            KeyringCredentialCipher cipher, CredentialMaterialCodec codec, CredentialRecord record, long versionId) {
        transactions.required(() -> {
            repository.insert(record, new CredentialVersion(versionId, record.scope(), record.id(), record.currentVersion(),
                            record.kind(), null, record.createdBy(), record.createdAt(), new io.saasforge.credential.core.model.CredentialMaterialFacts(CredentialKind.API_KEY, null, null, null, null)),
                    new CredentialSecret(versionId + 1, record.scope(), record.id(), versionId, record.currentVersion(),
                            cipher.encrypt(record.scope(), record.id(), record.currentVersion(), record.kind().name(),
                                    CredentialPurpose.LONG_TERM, codec.encode(new CredentialMaterial.ApiKey("fixture-key"))), 0, null),
                    new CredentialAction(versionId + 2, record.scope(), record.id(), CredentialActionType.CREATE,
                            null, record.currentVersion(), record.createdBy(), record.createdAt()));
            return null;
        });
    }
}
