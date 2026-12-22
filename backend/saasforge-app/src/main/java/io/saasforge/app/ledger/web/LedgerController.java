package io.saasforge.app.ledger.web;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.ledger.core.LedgerErrors;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class LedgerController {
    private final ObjectProvider<LedgerService> services;
    private final JsonMapper json = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public LedgerController(ObjectProvider<LedgerService> services) {
        this.services = services;
    }
    @GetMapping("/ledgers")
    public WebResponse<List<LedgerWebMapper.Definition>> catalog() {
        return WebResponse.success(service().catalog(SecurityContextHolder.requireContext()).stream().map(LedgerWebMapper::definition).toList());
    }
    @PostMapping("/ledgers/{code}/queries")
    public WebResponse<LedgerWebMapper.Page> query(@PathVariable String code, HttpServletRequest request) throws IOException {
        var input = LedgerWebMapper.query(body(request));
        return WebResponse.success(LedgerWebMapper.page(service().query(SecurityContextHolder.requireContext(), code,
                input.version(), input.parameters(), input.groupBy(), input.idempotencyKey())));
    }
    @GetMapping("/ledger-views/{id}")
    public WebResponse<LedgerWebMapper.Page> view(@PathVariable Long id,
                                                @RequestParam(defaultValue = "1") int pageNo,
                                                @RequestParam(defaultValue = "20") int pageSize) {
        return WebResponse.success(LedgerWebMapper.page(service().view(SecurityContextHolder.requireContext(), id, pageNo, pageSize)));
    }
    @PostMapping("/ledger-views/{id}/drill")
    public WebResponse<LedgerWebMapper.Page> drill(@PathVariable Long id, HttpServletRequest request) throws IOException {
        return WebResponse.success(LedgerWebMapper.page(service().drill(SecurityContextHolder.requireContext(), id, LedgerWebMapper.rowKey(body(request)))));
    }
    @GetMapping("/ledger-views/{id}/rows/{rowKey}/lineage")
    public WebResponse<LedgerModel.Lineage> lineage(@PathVariable Long id, @PathVariable String rowKey) {
        return WebResponse.success(service().lineage(SecurityContextHolder.requireContext(), id, rowKey));
    }
    private JsonNode body(HttpServletRequest request) throws IOException {
        byte[] bytes = BoundedRequestBodyReader.read(request, 65536);
        try { return json.readTree(bytes); }
        catch (tools.jackson.core.JacksonException exception) { throw LedgerErrors.invalid("LEDGER_QUERY_INVALID"); }
    }
    private LedgerService service() {
        var service = services.getIfAvailable();
        if (service == null) throw LedgerErrors.unavailable();
        return service;
    }
}
