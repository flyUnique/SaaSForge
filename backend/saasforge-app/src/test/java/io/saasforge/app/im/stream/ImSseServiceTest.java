package io.saasforge.app.im.stream;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImScope;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImSseServiceTest {
    @Test void shutdownClosesSubscriptionsAndRejectsNewConnections() throws Exception {
        var queries=mock(ImEventService.class);
        var identity=new ImExecutionIdentity("fixture",new ImScope(1L,2L),3L,4L);
        when(queries.capture(any(),eq(5L))).thenReturn(identity);
        when(queries.replay(eq(identity),eq(5L),anyLong(),anyInt()))
                .thenReturn(new ImEventService.Page(List.of(),0L,false));
        var service=new ImSseService(queries,new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(),org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        var request=new MockHttpServletRequest(); request.setAsyncSupported(true);
        var response=new HttpServletResponseWrapper(new MockHttpServletResponse()) {
            @Override public ServletOutputStream getOutputStream() { return new ServletOutputStream() {
                public boolean isReady() { return false; }
                public void setWriteListener(WriteListener listener) { }
                public void write(int value) { throw new AssertionError("not ready"); }
            }; }
        };
        service.connect(null,5L,0,request,response);
        assertThat(service).isInstanceOf(AutoCloseable.class);
        ((AutoCloseable)(Object)service).close();
        assertThat(request.isAsyncStarted()).isFalse();
        org.assertj.core.api.Assertions.assertThatThrownBy(()->service.connect(null,5L,0,request,response))
                .hasMessageContaining("IM_STREAM_UNAVAILABLE");
    }
    @Test void unwritableSubscriberClosesAtBoundedBufferAndDoesNotBlockAnotherSubscriber() throws Exception {
        var queries=mock(ImEventService.class);
        var identity=new ImExecutionIdentity("fixture",new ImScope(1L,2L),3L,4L);
        when(queries.capture(any(),eq(5L))).thenReturn(identity);
        when(queries.replay(eq(identity),eq(5L),anyLong(),anyInt())).thenAnswer(call->{
            long cursor=call.getArgument(2);
            return new ImEventService.Page(List.of(new ImEventService.Event(cursor+1,"MODE",5L,null,"BOT",null,null,null,null,null,Instant.EPOCH,null,null,"BOT:null")),cursor+1,true);
        });
        var service=new ImSseService(queries,new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(),org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        var request=new MockHttpServletRequest();request.setAsyncSupported(true);
        var response=new MockHttpServletResponse();
        var blocked=new HttpServletResponseWrapper(response) {
            @Override public ServletOutputStream getOutputStream() { return new ServletOutputStream() {
                public boolean isReady() { return false; }
                public void setWriteListener(WriteListener listener) { }
                public void write(int value) { throw new AssertionError("must not write while not ready"); }
            }; }
        };
        service.connect(null,5L,0,request,blocked);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).until(()->!request.isAsyncStarted());
        when(queries.replay(eq(identity),eq(5L),anyLong(),anyInt())).thenReturn(new ImEventService.Page(List.of(),99L,false));
        var next=new MockHttpServletRequest();next.setAsyncSupported(true);
        var nextResponse=new MockHttpServletResponse();
        var ready = new HttpServletResponseWrapper(nextResponse) {
            @Override public ServletOutputStream getOutputStream() throws java.io.IOException {
                var delegate=nextResponse.getOutputStream();
                return new ServletOutputStream() {
                    public boolean isReady() { return true; }
                    public void setWriteListener(WriteListener listener) { }
                    public void write(int value) throws java.io.IOException { delegate.write(value); }
                };
            }
        };
        service.connect(null,5L,0,next,ready);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(()->assertThat(nextResponse.getContentAsString()).contains("id: 99","event: heartbeat"));
        next.getAsyncContext().complete();
    }
    @Test void blockedReaderMakesShutdownExplicitlyIncompleteAndRetainsOwnershipUntilExit() throws Exception {
        var queries = mock(ImEventService.class);
        var identity = new ImExecutionIdentity("fixture",new ImScope(1L,2L),3L,4L);
        when(queries.capture(any(),eq(5L))).thenReturn(identity);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var reader = new java.util.concurrent.atomic.AtomicReference<Thread>();
        when(queries.replay(eq(identity),eq(5L),anyLong(),anyInt())).thenAnswer(call -> {
            reader.set(Thread.currentThread()); entered.countDown();
            release.await(); // Models acquisition/custom callback outside the statement deadline.
            return new ImEventService.Page(List.of(),0L,false);
        });
        var service = new ImSseService(queries,new tools.jackson.databind.json.JsonMapper(),org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        var request = new MockHttpServletRequest(); request.setAsyncSupported(true);
        var response = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
            @Override public ServletOutputStream getOutputStream() { return new ServletOutputStream() {
                public boolean isReady() { return false; }
                public void setWriteListener(WriteListener listener) { }
                public void write(int value) { throw new AssertionError("closed"); }
            }; }
        };
        try {
            service.connect(null,5L,0,request,response);
            assertThat(entered.await(2,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();
            org.assertj.core.api.Assertions.assertThatThrownBy(service::close).hasMessage("IM_STREAM_SHUTDOWN_INCOMPLETE");
            assertThat(Duration.ofNanos(System.nanoTime()-start)).isBetween(Duration.ofSeconds(9),Duration.ofSeconds(12));
            assertThat(request.isAsyncStarted()).isFalse();
            assertThat(reader.get().isAlive()).isTrue();
            assertThat(reader.get().isInterrupted()).isFalse();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.connect(null,5L,0,request,response)).hasMessageContaining("IM_STREAM_UNAVAILABLE");
            var second = java.util.concurrent.CompletableFuture.runAsync(service::close);
            Thread.sleep(100);
            assertThat(second.isDone()).as("timed-out reader must remain owned").isFalse();
            release.countDown(); second.get(2,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(reader.get().isAlive()).isFalse();
        } finally { release.countDown(); service.close(); }
    }

}
