package io.saasforge.app.im.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.io.IOException;
import java.util.Collections;

@RestController
@RequestMapping("/api/v1/im/webhooks")
public final class ImWebhookController {
    private final ObjectProvider<ImIngressService> ingress;
    public ImWebhookController(ObjectProvider<ImIngressService> ingress) { this.ingress=ingress; }
    @PublicApi
    @PostMapping(value="/{channelKey}",produces="application/json")
    public WebResponse<ImMessageService.Acceptance> receive(@PathVariable String channelKey,HttpServletRequest request) throws IOException {
        byte[] bytes=BoundedRequestBodyReader.read(request,65536);
        var service=ingress.getIfAvailable(); if(service==null) { throw new ImException("IM_FEATURE_UNAVAILABLE"); }
        return WebResponse.success(service.signed(channelKey,header(request,"X-Im-Timestamp"),header(request,"X-Im-Signature"),bytes));
    }
    private static String header(HttpServletRequest request,String name) {
        var values=Collections.list(request.getHeaders(name));
        ImRules.require(values.size()==1 && values.getFirst().length()<=128,"IM_SIGNATURE_INVALID"); return values.getFirst();
    }
}
