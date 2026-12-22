package io.saasforge.document.port;

import java.util.Map;

public interface DocxTextTemplateRenderPort {

    byte[] render(byte[] templateDocx, Map<String, String> variables);
}
