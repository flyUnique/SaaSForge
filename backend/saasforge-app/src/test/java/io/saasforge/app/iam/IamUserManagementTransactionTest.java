package io.saasforge.app.iam;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import io.saasforge.iam.application.CreateIamUserCommand;
import io.saasforge.iam.application.IamAccountConflictException;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.IamUserManagementService;
import io.saasforge.iam.core.tenant.IamTenant;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.tenant.IamUserTenant;
import io.saasforge.iam.core.tenant.IamUserTenantStatus;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserAccountConflictException;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class IamUserManagementTransactionTest {

    private static final Long ACTOR_ID = 1002L;
    private static final Long TENANT_ID = 1L;
    private static final Long MISSING_TENANT_ID = 9999L;
    private static final Instant NOW = Instant.parse("2026-07-10T08:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static AnnotationConfigApplicationContext context;
    private static JdbcTemplate jdbcTemplate;
    private static TestIdSupplier idSupplier;
    private static JdbcUserRepository userRepository;
    private static IamUserManagementService service;

    @BeforeAll
    static void startContext() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        TestConfiguration.jdbcUrl = POSTGRES.getJdbcUrl();
        TestConfiguration.username = POSTGRES.getUsername();
        TestConfiguration.password = POSTGRES.getPassword();
        context = new AnnotationConfigApplicationContext(TestConfiguration.class);
        jdbcTemplate = context.getBean(JdbcTemplate.class);
        idSupplier = context.getBean(TestIdSupplier.class);
        userRepository = context.getBean(JdbcUserRepository.class);
        service = context.getBean(IamUserManagementService.class);
    }

    @AfterAll
    static void closeContext() {
        if (context != null) {
            context.close();
        }
    }

    @BeforeEach
    void cleanTestRows() {
        jdbcTemplate.update("delete from sys_user_tenant where user_id >= 9900");
        jdbcTemplate.update("delete from sys_user where id >= 9900");
        idSupplier.reset();
        userRepository.setHideAccountLookup(false);
    }

    @Test
    void createsGlobalUserAndFirstActiveMembershipWithSameClockInstant() {
        idSupplier.add(9900L, 9901L);

        IamUser user = service.createUser(command(TENANT_ID, "transaction-user"));

        assertThat(user.userId()).isEqualTo(9900L);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from sys_user where id = 9900 and username = 'transaction-user'",
                Integer.class
        )).isOne();
        assertThat(jdbcTemplate.queryForObject(
                "select status from sys_user_tenant where id = 9901",
                String.class
        )).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                "select created_at = updated_at and created_at = ? from sys_user_tenant where id = 9901",
                Boolean.class,
                Timestamp.from(NOW)
        )).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "select created_at = ? and updated_at = ? from sys_user where id = 9900",
                Boolean.class,
                Timestamp.from(NOW),
                Timestamp.from(NOW)
        )).isTrue();
    }

    @Test
    void rollsBackGlobalUserWhenMembershipInsertFailsUniqueValidation() {
        long existingMembershipId = jdbcTemplate.queryForObject("select min(id) from sys_user_tenant", Long.class);
        idSupplier.add(9902L, existingMembershipId);

        assertThatThrownBy(() -> service.createUser(command(TENANT_ID, "rollback-membership")))
                .isInstanceOf(RuntimeException.class)
                .rootCause()
                .isInstanceOf(SQLException.class)
                .satisfies(cause -> assertThat(((SQLException) cause).getSQLState()).isEqualTo("23505"));

        assertThat(count("sys_user", "id", 9902L)).isZero();
        assertThat(count("sys_user_tenant", "id", existingMembershipId)).isOne();
    }

    @Test
    void rejectsMissingTenantBeforeWritingUserOrMembership() {
        idSupplier.add(9902L, 9903L);
        assertThatThrownBy(() -> service.createUser(command(MISSING_TENANT_ID, "missing-tenant")))
                .isInstanceOf(io.saasforge.iam.application.IamAuthenticationException.class)
                .hasMessage("tenant not found");
        assertThat(count("sys_user", "id", 9902L)).isZero();
        assertThat(count("sys_user_tenant", "id", 9903L)).isZero();
    }

    @Test
    void globalIdentifierInsertConflictDoesNotCreateMembership() {
        idSupplier.add(9904L, 9905L);
        userRepository.setHideAccountLookup(true);

        assertThatThrownBy(() -> service.createUser(command(TENANT_ID, "admin")))
                .isInstanceOf(IamAccountConflictException.class);

        assertThat(count("sys_user", "id", 9904L)).isZero();
        assertThat(count("sys_user_tenant", "id", 9905L)).isZero();
    }

    private int count(String table, String column, Long id) {
        return jdbcTemplate.queryForObject(
                "select count(*) from " + table + " where " + column + " = ?",
                Integer.class,
                id
        );
    }

    private static CreateIamUserCommand command(Long tenantId, String username) {
        return new CreateIamUserCommand(
                new SecurityContext(
                        new TenantContext(tenantId, "tenant", "PLATFORM", "Tenant", 1),
                        new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                        new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID, "Administrator", "INTERNAL"),
                        Set.of("SUPER_ADMIN"),
                        Set.of(),
                        List.of(),
                        "trace-transaction"
                ),
                IamUserType.INTERNAL,
                username,
                null,
                null,
                "secret",
                "Transaction User"
        );
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TestConfiguration {

        private static String jdbcUrl;
        private static String username;
        private static String password;

        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(jdbcUrl, username, password);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        TestIdSupplier testIdSupplier() {
            return new TestIdSupplier();
        }

        @Bean
        JdbcUserRepository userRepository(JdbcTemplate jdbcTemplate) {
            return new JdbcUserRepository(jdbcTemplate);
        }

        @Bean
        IamUserTenantRepository membershipRepository(JdbcTemplate jdbcTemplate) {
            return new JdbcMembershipRepository(jdbcTemplate);
        }

        @Bean
        IamTenantService tenantService(JdbcTemplate jdbcTemplate) {
            return new IamTenantService(new JdbcTenantRepository(jdbcTemplate));
        }

        @Bean
        PasswordHasher passwordHasher() {
            return new PasswordHasher() {
                @Override
                public String hash(String rawPassword) {
                    return "hashed-" + rawPassword;
                }

                @Override
                public boolean matches(String rawPassword, String passwordHash) {
                    return hash(rawPassword).equals(passwordHash);
                }
            };
        }

        @Bean
        IamUserManagementService userManagementService(
                IamTenantService tenantService,
                JdbcUserRepository userRepository,
                IamUserTenantRepository membershipRepository,
                PasswordHasher passwordHasher,
                TestIdSupplier idSupplier
        ) {
            return new IamUserManagementService(
                    tenantService,
                    userRepository,
                    membershipRepository,
                    passwordHasher,
                    idSupplier,
                    Clock.fixed(NOW, ZoneOffset.UTC)
            );
        }
    }

    private static final class JdbcUserRepository implements IamUserRepository {

        private final JdbcTemplate jdbcTemplate;
        private boolean hideAccountLookup;

        private JdbcUserRepository(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        void setHideAccountLookup(boolean hideAccountLookup) {
            this.hideAccountLookup = hideAccountLookup;
        }

        @Override
        public boolean update(IamUser user, long expectedVersion) {
            var previous = findById(user.userId());
            if (previous.isEmpty() || previous.get().versionNo() != expectedVersion) {
                return false;
            }
            if (user.versionNo() == expectedVersion) {
                return true;
            }
            return jdbcTemplate.update("""
                    update sys_user set mobile=?,email=?,password_hash=?,display_name=?,status=?,updated_at=?,
                        updated_by_type=?,updated_by_id=?,updated_execution_reference=?,version_no=?
                    where id=? and version_no=?
                    """, user.mobile(), user.email(), user.passwordHash(), user.displayName(), user.status().name(),
                    Timestamp.from(user.updatedAt()), user.updatedBy().type().name(), user.updatedBy().id(),
                    user.updatedBy().executionReference(), user.versionNo(), user.userId(), expectedVersion) == 1;
        }

        @Override
        public void insert(IamUser user) {
            try {
                jdbcTemplate.update("""
                        insert into sys_user (
                            id, user_type, username, mobile, email, password_hash, display_name,
                            status, mfa_enabled, last_login_at, created_at, updated_at,
                            created_by_type,created_by_id,created_execution_reference,
                            updated_by_type,updated_by_id,updated_execution_reference,version_no
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        user.userId(), user.userType().name(), user.username(), user.mobile(), user.email(),
                        user.passwordHash(), user.displayName(), user.status().name(), user.mfaEnabled(),
                        user.lastLoginAt() == null ? null : Timestamp.from(user.lastLoginAt()),
                        Timestamp.from(user.createdAt()),
                        Timestamp.from(user.updatedAt()),
                        user.createdBy().type().name(), user.createdBy().id(), user.createdBy().executionReference(),
                        user.updatedBy().type().name(), user.updatedBy().id(), user.updatedBy().executionReference(), user.versionNo()
                );
            } catch (DuplicateKeyException exception) {
                throw new IamUserAccountConflictException(exception);
            }
        }

        @Override
        public Optional<IamUser> findById(Long userId) {
            return jdbcTemplate.query(
                    "select * from sys_user where id = ?",
                    (resultSet, rowNum) -> mapUser(resultSet),
                    userId
            ).stream().findFirst();
        }

        @Override
        public Optional<IamUser> findByAccount(String account) {
            if (hideAccountLookup || account == null || account.isBlank()) {
                return Optional.empty();
            }
            return jdbcTemplate.query("""
                            select * from sys_user
                            where username = ? or mobile = ? or email = ?
                            """,
                    (resultSet, rowNum) -> mapUser(resultSet),
                    account,
                    account,
                    account
            ).stream().findFirst();
        }

        private static IamUser mapUser(java.sql.ResultSet resultSet) throws java.sql.SQLException {
            return new IamUser(
                    resultSet.getLong("id"),
                    IamUserType.valueOf(resultSet.getString("user_type")),
                    resultSet.getString("username"),
                    resultSet.getString("mobile"),
                    resultSet.getString("email"),
                    resultSet.getString("password_hash"),
                    resultSet.getString("display_name"),
                    IamUserStatus.valueOf(resultSet.getString("status")),
                    resultSet.getBoolean("mfa_enabled"),
                    resultSet.getTimestamp("last_login_at") == null
                            ? null : resultSet.getTimestamp("last_login_at").toInstant(),
                    resultSet.getTimestamp("created_at").toInstant(),
                    resultSet.getTimestamp("updated_at").toInstant(),
                    new MetadataMaintenanceActor(PrincipalType.valueOf(resultSet.getString("created_by_type")),
                            resultSet.getObject("created_by_id", Long.class), resultSet.getString("created_execution_reference")),
                    new MetadataMaintenanceActor(PrincipalType.valueOf(resultSet.getString("updated_by_type")),
                            resultSet.getObject("updated_by_id", Long.class), resultSet.getString("updated_execution_reference")),
                    resultSet.getLong("version_no"));
        }

        @Override
        public io.saasforge.iam.port.IamUserSearchPage pageActive(String keyword, long offset, int limit) {
                throw new UnsupportedOperationException("pageActive is not implemented");
            }
    }

    private static final class JdbcMembershipRepository implements IamUserTenantRepository {

        private final JdbcTemplate jdbcTemplate;

        private JdbcMembershipRepository(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        @Override
        public void save(IamUserTenant membership) {
            jdbcTemplate.update("""
                            insert into sys_user_tenant (id, user_id, tenant_id, status, created_at, updated_at)
                            values (?, ?, ?, ?, ?, ?)
                            """,
                    membership.membershipId(), membership.userId(), membership.tenantId(),
                    membership.status().name(), Timestamp.from(membership.createdAt()),
                    Timestamp.from(membership.updatedAt())
            );
        }

        @Override
        public List<IamUserTenant> findByUserId(Long userId) {
            return List.of();
        }

        @Override
        public List<IamUserTenant> findActiveByUserId(Long userId) {
            return findActive(userId, TENANT_ID).stream().toList();
        }

        @Override
        public Optional<IamUserTenant> findActive(Long userId, Long tenantId) {
            if (!ACTOR_ID.equals(userId)) {
                return Optional.empty();
            }
            return Optional.of(new IamUserTenant(
                    9800L, userId, tenantId, IamUserTenantStatus.ACTIVE, NOW, NOW
            ));
        }

        @Override
        public List<IamUserTenant> findByTenantId(Long tenantId) {
            return List.of();
        }

        @Override
        public void deleteByTenantId(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public java.util.Optional<io.saasforge.iam.core.tenant.IamUserTenant> find(Long userId, Long tenantId) {
                throw new UnsupportedOperationException("find is not implemented");
            }
    }

    private static final class JdbcTenantRepository implements IamTenantRepository {
        private final JdbcTemplate jdbcTemplate;

        private JdbcTenantRepository(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        @Override
        public java.util.List<IamTenant> findActiveForUserApp(Long userId, Long appId) {
            throw new UnsupportedOperationException("Authentication audience is not used by this fixture");
        }


        @Override
        public void save(IamTenant tenant) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public Optional<IamTenant> findById(Long tenantId) {
            return jdbcTemplate.query("select * from sys_tenant where id = ?", (row, index) -> new IamTenant(
                    row.getLong("id"), row.getString("tenant_code"), row.getString("tenant_name"),
                    IamTenantType.valueOf(row.getString("tenant_type")), IamTenantStatus.valueOf(row.getString("status")),
                    IamTenantIsolationMode.valueOf(row.getString("isolation_mode")),
                    row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant()
            ), tenantId).stream().findFirst();
        }

        @Override
        public Optional<IamTenant> findByCode(String tenantCode) {
            return Optional.empty();
        }

        @Override
        public List<IamTenant> findAll() {
            return List.of();
        }

        @Override
        public void delete(Long tenantId) {
            throw new UnsupportedOperationException("not used");
        }

        @Override
        public io.saasforge.iam.port.IamTenantCandidatePage pageCandidates(Long appId, String keyword, java.util.List<Long> ids, long offset, int limit) {
                throw new UnsupportedOperationException("pageCandidates is not implemented");
            }

        @Override
        public java.util.Set<Long> findActiveTenantIdsByAppId(Long appId) {
                throw new UnsupportedOperationException("findActiveTenantIdsByAppId is not implemented");
            }
    }

    private static final class TestIdSupplier implements java.util.function.Supplier<Long> {

        private final ConcurrentLinkedQueue<Long> ids = new ConcurrentLinkedQueue<>();

        void add(Long... values) {
            ids.addAll(List.of(values));
        }

        void reset() {
            ids.clear();
        }

        @Override
        public Long get() {
            return ids.remove();
        }
    }
}
