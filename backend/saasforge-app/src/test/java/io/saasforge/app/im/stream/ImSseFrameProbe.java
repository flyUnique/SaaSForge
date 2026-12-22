package io.saasforge.app.im.stream;

import io.saasforge.security.SecurityContext;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Exercises the actual nonblocking servlet writer; no serialization hook in production. */
public final class ImSseFrameProbe {
    private ImSseFrameProbe() { }

    public static String firstFrame(ImSseService service, SecurityContext context, Long conversation, long after) throws Exception {
        var request = new MockHttpServletRequest();
        request.setAsyncSupported(true);
        var frame = new CompletableFuture<String>();
        var bytes = new ByteArrayOutputStream();
        var response = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
            @Override public ServletOutputStream getOutputStream() {
                return new ServletOutputStream() {
                    @Override public boolean isReady() { return true; }
                    @Override public void setWriteListener(WriteListener listener) { }
                    @Override public void write(int value) { bytes.write(value); }
                    @Override public void flush() { frame.complete(bytes.toString(StandardCharsets.UTF_8)); }
                };
            }
        };
        service.connect(context, conversation, after, request, response);
        try {
            return frame.get(3, TimeUnit.SECONDS);
        } finally {
            if (request.isAsyncStarted()) { request.getAsyncContext().complete(); }
        }
    }
}
