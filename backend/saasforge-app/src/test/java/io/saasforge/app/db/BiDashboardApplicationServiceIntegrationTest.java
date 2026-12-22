package io.saasforge.app.db;

import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class BiDashboardApplicationServiceIntegrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private BiDashboardApplicationService service;

    @Autowired
    private BiDashboardRepository dashboardRepository;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void applicationServiceBeanExistsAndRejectsInvalidContextBeforePersistence() {
        assertThatThrownBy(() -> service.create(
                customer(), null))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_CONTEXT_INVALID");
    }

    @Test
    void dashboardLocksRequireApplicationTransaction() {
        assertThatThrownBy(() -> dashboardRepository.lock(1L, 1L))
                .hasMessage("BI repository lock requires an active transaction");
    }

    private static SecurityContext customer() {
        return new SecurityContext(
                new TenantContext(5L, "admin", "ADMIN", "Admin tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 701L, "Customer", null),
                Set.of("bi:dashboard:write"), Set.of(), List.of(), "trace-dashboard");
    }
}
