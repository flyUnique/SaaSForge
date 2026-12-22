package io.saasforge.ocr.adapter.persistence.mybatis;

import io.saasforge.ocr.port.OcrNativeIdentityLookup;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.ExecutionScope;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcOcrNativeIdentityLookup implements OcrNativeIdentityLookup {
    private final JdbcTemplate jdbc;
    private final OcrNativeRecognitionRepository facts;
    public JdbcOcrNativeIdentityLookup(JdbcTemplate jdbc,OcrNativeRecognitionRepository facts){this.jdbc=Objects.requireNonNull(jdbc);this.facts=Objects.requireNonNull(facts);}
    @Override public Optional<OcrNativeRecognitionRepository.Fact> findByIdentity(Long tenant,Long app,String identity) {
        ExecutionScope.APP.validate(tenant,app);
        if(identity==null || !identity.matches("[A-Za-z0-9:._-]{1,200}"))throw new IllegalArgumentException("OCR_NATIVE_ID_INVALID");
        var ids=jdbc.queryForList("select id from ocr_recognition where tenant_id=? and source_app_id=? and native_call_identity=?",Long.class,tenant,app,identity);
        return ids.isEmpty()?Optional.empty():facts.find(tenant,app,ids.getFirst());
    }
}
