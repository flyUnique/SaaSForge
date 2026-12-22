package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.port.AiNativeIdentityLookup;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.security.ExecutionScope;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcAiNativeIdentityLookup implements AiNativeIdentityLookup {
    private final JdbcTemplate jdbc;
    private final AiNativeModelRepository facts;
    public JdbcAiNativeIdentityLookup(JdbcTemplate jdbc,AiNativeModelRepository facts){this.jdbc=Objects.requireNonNull(jdbc);this.facts=Objects.requireNonNull(facts);}
    @Override public Optional<AiNativeModelRepository.Fact> findByIdentity(Long tenant,Long app,String identity) {
        ExecutionScope.APP.validate(tenant,app);
        if(identity==null || !identity.matches("[A-Za-z0-9:._-]{1,200}"))throw new IllegalArgumentException("AI_NATIVE_ID_INVALID");
        var ids=jdbc.queryForList("select id from ai_invocation where tenant_id=? and source_app_id=? and native_call_identity=?",Long.class,tenant,app,identity);
        return ids.isEmpty()?Optional.empty():facts.find(tenant,app,ids.getFirst());
    }
}
