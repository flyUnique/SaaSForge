package io.saasforge.app.im.stream;

import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImRules;
import io.saasforge.security.SecurityContext;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

/** Servlet nonblocking writes isolate subscribers from durable producers and from each other. */
public final class ImSseService implements AutoCloseable {
    public record ReplayReads(TransactionOperations operations) { }
    private final ImEventService events;
    private final ObjectMapper json;
    private final TransactionOperations reads;
    private final Semaphore connections=new Semaphore(64);
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final java.util.Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicInteger> perPrincipal=new ConcurrentHashMap<>();
    public ImSseService(ImEventService events,ObjectMapper json,TransactionOperations reads) {
        this.events=events;this.json=json;this.reads=reads;
    }
    public void connect(SecurityContext context,Long conversation,long after,HttpServletRequest request,HttpServletResponse response) throws IOException {
        connect(context, conversation, after, request, response, false, null);
    }

    public void connectAgUi(SecurityContext context, Long conversation, long after,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        connect(context, conversation, after, request, response, true, null);
    }

    public void connectRun(SecurityContext context, Long conversation, long after, String runId,
            Supplier<ImMessageService.Acceptance> submit,
            BiFunction<SecurityContext, Long, List<Map<String, Object>>> completion,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        connect(context, conversation, after, request, response, true, new RunRequest(runId, submit, completion));
    }

    private record RunRequest(String id, Supplier<ImMessageService.Acceptance> submit,
                              BiFunction<SecurityContext, Long, List<Map<String, Object>>> completion) {}

    private record Run(String id, ImMessageService.Acceptance receipt,
                       BiFunction<SecurityContext, Long, List<Map<String, Object>>> completion) {}

    private void connect(SecurityContext context, Long conversation, long after,
            HttpServletRequest request, HttpServletResponse response, boolean agUi, RunRequest runRequest) throws IOException {
        ImRules.require(!stopped.get(), "IM_STREAM_UNAVAILABLE");
        ImExecutionIdentity identity = events.capture(context, conversation);
        ImRules.require(after >= 0, "IM_INVALID_CURSOR");
        String key = identity.scope() + ":" + identity.principalId();
        AtomicBoolean admitted = new AtomicBoolean();
        perPrincipal.compute(key, (ignored, count) -> {
            if (count == null) { count = new java.util.concurrent.atomic.AtomicInteger(); }
            if (count.get() < 4) { count.incrementAndGet(); admitted.set(true); }
            return count;
        });
        ImRules.require(admitted.get(), "IM_STREAM_LIMIT");
        if (!connections.tryAcquire()) { releasePrincipal(key); throw new ImException("IM_STREAM_LIMIT"); }
        AtomicBoolean released = new AtomicBoolean();
        Runnable release = () -> {
            if (released.compareAndSet(false, true)) { releasePrincipal(key); connections.release(); }
        };
        Client client = null;
        AsyncContext async = null;
        try {
            // Reserve the subscriber before mutating. A stream capacity rejection leaves the send unsubmitted.
            Run run = runRequest == null ? null : new Run(runRequest.id(), runRequest.submit().get(), runRequest.completion());
            response.setStatus(200);
            response.setContentType("text/event-stream");
            response.setCharacterEncoding("UTF-8");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Accel-Buffering", "no");
            async = request.startAsync();
            async.setTimeout(60000);
            client = new Client(async, response.getOutputStream(), identity, conversation, after, release, agUi, run);
            clients.add(client);
            if (stopped.get()) {
                throw new IllegalStateException("IM_STREAM_UNAVAILABLE");
            }
            async.addListener(client);
            client.output.setWriteListener(client);
            client.start();
        } catch (RuntimeException | IOException failure) {
            if (client != null) { client.close(); }
            else {
                if (async != null) { try { async.complete(); } catch (IllegalStateException completed) { /* already completed */ } }
                release.run();
            }
            throw failure;
        }
    }
    private void releasePrincipal(String key) {
        perPrincipal.computeIfPresent(key, (ignored, count) -> count.decrementAndGet() == 0 ? null : count);
    }
    @Override public void close() {
        stopped.set(true);
        var draining = List.copyOf(clients);
        draining.forEach(Client::close);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        for (var client : draining) {
            if (!client.awaitExit(deadline)) {
                // Keep still-active readers registered: this is explicitly incomplete shutdown.
                // Interrupting virtual-thread JDBC IO would close a pooled PostgreSQL socket.
                throw new IllegalStateException("IM_STREAM_SHUTDOWN_INCOMPLETE");
            }
        }
    }
    private final class Client implements WriteListener,AsyncListener {
        final AsyncContext async; final ServletOutputStream output; final ImExecutionIdentity identity;
        final Long conversation; final Runnable release; final AtomicBoolean closed=new AtomicBoolean();
        record Pending(long cursor,boolean heartbeat,int size) {}
        final ArrayDeque<Pending> pending=new ArrayDeque<>(); long cursor; int bytes; long oldest; long heartbeat;
        final Thread reader;
        final CountDownLatch exited = new CountDownLatch(1);
        final Object outputLock = new Object();
        boolean started;
        final boolean agUi;
        final Run run;

        Client(AsyncContext async,ServletOutputStream output,ImExecutionIdentity identity,Long conversation,long cursor,Runnable release,boolean agUi,Run run) {
            this.async=async;this.output=output;this.identity=identity;this.conversation=conversation;this.cursor=cursor;this.release=release;
            this.agUi = agUi; this.run = run;
            this.reader=Thread.ofVirtual().name("im-sse-replay").unstarted(this::read);
        }
        synchronized void start() {
            if (closed.get()) { finish(); return; }
            started=true;
            reader.start();
        }
        private ImEventService.Page replay(long after,int limit) {
            return reads.execute(tx -> events.replay(identity,conversation,after,limit));
        }
        private void read() {
            try {
                if (run != null) {
                    if (!awaitWritable()) {
                        return;
                    }
                    reads.execute(tx -> events.validate(identity, conversation));
                    write(agUiFrame(null, ImAgUiEvents.started(conversation, run.id(), run.receipt())));
                    // Terminal duplicates can read their exact result immediately. For an active receipt,
                    // the terminal event must be newer than the cursor sampled before admission.
                    if (terminal(run.receipt().state().name())) {
                        if (awaitWritable()) {
                            completeRun();
                        }
                        return;
                    }
                }
                while(!closed.get()) {
                    // Each poll and each frame has its own fresh current-authorization transaction.
                    var page=replay(cursor,10);
                    if (closed.get()) { return; }
                    for (var event : page.items()) {
                        if (run == null || endsRun(event)) {
                            enqueue(new Pending(event.cursor(), false, frame(event).length));
                        }
                    }
                    cursor=page.nextCursor();
                    long now=System.nanoTime();
                    if(now-heartbeat>10_000_000_000L) { enqueue(new Pending(cursor,true,64)); heartbeat=now; }
                    drain();
                    if(!pending.isEmpty()&&now-oldest>2_000_000_000L) { throw new IOException("slow subscriber"); }
                    if(!page.hasMore() && !closed.get()) { LockSupport.parkNanos(this,250_000_000L); }
                }
            } catch(Exception ended) { close(); }
            finally { close(); pending.clear(); bytes=0; finish(); }
        }
        private void finish() {
            clients.remove(this);
            release.run();
            exited.countDown();
        }
        boolean awaitExit(long deadline) {
            try {
                if (!exited.await(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS)) { return false; }
                // Completion bookkeeping precedes the final return of the virtual reader.
                if (started && reader != Thread.currentThread()) {
                    reader.join(java.time.Duration.ofNanos(Math.max(1,deadline-System.nanoTime())));
                }
                return !reader.isAlive();
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        private byte[] agUiFrame(Long cursor, Map<String, Object> event) {
            String id = cursor == null ? "" : "id: " + cursor + "\n";
            return (id + "data: " + json.writeValueAsString(event) + "\n\n").getBytes(StandardCharsets.UTF_8);
        }

        private byte[] frame(ImEventService.Event event) throws IOException {
            if (agUi) {
                return agUiFrame(event.cursor(), ImAgUiEvents.event(conversation, event));
            }
            return ("id: "+event.cursor()+"\nevent: "+event.kind()+"\ndata: "+json.writeValueAsString(event)+"\n\n").getBytes(StandardCharsets.UTF_8);
        }
        void enqueue(Pending event) throws IOException {
            if(closed.get()) { return; }
            if(pending.size()>=16||bytes+event.size()>65536) { throw new IOException("subscriber buffer exceeded"); }
            if(pending.isEmpty()) { oldest=System.nanoTime(); }
            // Retain only durable cursor metadata: never queue already-authorized plaintext for later disclosure.
            pending.add(event);bytes+=event.size();drain();
        }
        private void drain() throws IOException {
            try {
                while(!closed.get()&&!pending.isEmpty()&&output.isReady()) {
                    Pending value=pending.remove();bytes-=value.size();
                    // The client may have stopped being writable after page authorization. Re-read the exact
                    // event with current session, membership, audience, lifecycle and source authorization.
                    var page=replay(value.heartbeat()?value.cursor():value.cursor()-1,1);
                    if(closed.get()) { return; }
                    byte[] encoded;
                    if (value.heartbeat()) {
                        encoded = agUi ? agUiFrame(run == null ? value.cursor() : null, ImAgUiEvents.heartbeat())
                                : ("id: " + value.cursor() + "\nevent: heartbeat\ndata: {}\n\n").getBytes(StandardCharsets.UTF_8);
                    }
                    else {
                        var current=page.items().stream().filter(e->e.cursor()==value.cursor()).findFirst();
                        if (current.isEmpty()) { continue; }
                        if (run != null) {
                            if (endsRun(current.get())) {
                                completeRun();
                            }
                            continue;
                        }
                        encoded = frame(current.get());
                    }
                    write(encoded);
                }
            } catch(RuntimeException denied) { close(); }
        }
        private boolean awaitWritable() {
            while (!closed.get() && !output.isReady()) {
                LockSupport.parkNanos(this, 250_000_000L);
            }
            return !closed.get();
        }
        private boolean endsRun(ImEventService.Event event) {
            return "QUEUE".equals(event.kind()) && run.receipt().dispatchId().equals(event.referenceId())
                    && terminal(event.state());
        }
        private boolean terminal(String state) {
            return "COMPLETE".equals(state) || "FAILED".equals(state) || "CANCELLED".equals(state);
        }
        private void completeRun() throws IOException {
            var result = reads.execute(tx -> run.completion().apply(events.validate(identity, conversation),
                    run.receipt().dispatchId()));
            var frames = new java.io.ByteArrayOutputStream();
            result.forEach(frame -> frames.writeBytes(agUiFrame(null, frame)));
            write(frames.toByteArray());
            close();
        }

        private void write(byte[] encoded) throws IOException {
            synchronized (outputLock) {
                if (!closed.get()) {
                    output.write(encoded);
                    output.flush();
                }
            }
        }

        @Override public void onWritePossible() { LockSupport.unpark(reader); }
        @Override public void onError(Throwable error) { close(); }
        void close() {
            if(!closed.compareAndSet(false,true)) { return; }
            LockSupport.unpark(reader);
            synchronized(outputLock) {
                try { async.complete(); } catch(IllegalStateException completed) { /* already completed */ }
            }
            synchronized(this) { if(!started) { finish(); } }
        }
        @Override public void onComplete(AsyncEvent event) { close(); }
        @Override public void onTimeout(AsyncEvent event) { close(); }
        @Override public void onError(AsyncEvent event) { close(); }
        @Override public void onStartAsync(AsyncEvent event) { }
    }
}
