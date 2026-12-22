package io.saasforge.sandbox.e2b;

import com.google.protobuf.ByteString;
import process.ProcessOuterClass;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class E2bProcessConnectClient {

    private static final String SERVICE = "process.Process";

    private final E2bConnectRpcTransport transport;

    public E2bProcessConnectClient(E2bConnectRpcTransport transport) {
        this.transport = Objects.requireNonNull(transport, "transport must not be null");
    }

    public ProcessOuterClass.ListResponse list(E2bConnectRpcTransport.Endpoint endpoint, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "List", ProcessOuterClass.ListRequest.getDefaultInstance(),
                ProcessOuterClass.ListResponse.parser(), deadline);
    }

    public List<ProcessOuterClass.ProcessEvent> run(
            E2bConnectRpcTransport.Endpoint endpoint, String executable, List<String> args,
            byte[] input, Instant deadline
    ) {
        List<ProcessOuterClass.StartResponse> started = start(endpoint, executable, args, "/",
                Map.of("PATH", "/usr/local/bin:/usr/bin:/bin", "PYTHONNOUSERSITE", "1"), false, 80, 24,
                "saasforge-file-helper", true, deadline);
        int pid = started.stream().map(ProcessOuterClass.StartResponse::getEvent)
                .filter(ProcessOuterClass.ProcessEvent::hasStart).findFirst()
                .orElseThrow(() -> new E2bDataPlaneException(
                        "E2B Python file helper could not start; template requires Python 3", 0,
                        "template_dependency_missing", false))
                .getStart().getPid();
        sendInput(endpoint, pid, input, false, deadline);
        closeStdin(endpoint, pid, deadline);
        return connect(endpoint, pid, deadline).stream().map(ProcessOuterClass.ConnectResponse::getEvent).toList();
    }

    public List<ProcessOuterClass.StartResponse> start(
            E2bConnectRpcTransport.Endpoint endpoint,
            String executable,
            List<String> args,
            String cwd,
            Map<String, String> environment,
            boolean pty,
            int columns,
            int rows,
            String tag,
            boolean stdin,
            Instant deadline
    ) {
        ProcessOuterClass.ProcessConfig process = ProcessOuterClass.ProcessConfig.newBuilder()
                .setCmd(requireText(executable, "executable"))
                .addAllArgs(List.copyOf(args))
                .setCwd(requireText(cwd, "cwd"))
                .putAllEnvs(Map.copyOf(environment))
                .build();
        ProcessOuterClass.StartRequest.Builder request = ProcessOuterClass.StartRequest.newBuilder()
                .setProcess(process)
                .setTag(requireText(tag, "tag"))
                .setStdin(stdin);
        if (pty) {
            request.setPty(pty(columns, rows));
        }
        ProcessOuterClass.StartRequest startRequest = request.build();
        return transport.serverStreamingUntil(endpoint, SERVICE, "Start", startRequest,
                ProcessOuterClass.StartResponse.parser(), deadline,
                response -> response.hasEvent()
                        && (response.getEvent().hasStart() || response.getEvent().hasEnd()));
    }

    public List<ProcessOuterClass.ConnectResponse> connect(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            Instant deadline
    ) {
        ProcessOuterClass.ConnectRequest request = ProcessOuterClass.ConnectRequest.newBuilder()
                .setProcess(selector(pid))
                .build();
        return transport.serverStreaming(endpoint, SERVICE, "Connect", request,
                ProcessOuterClass.ConnectResponse.parser(), deadline);
    }

    public void attach(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            Instant deadline
    ) {
        ProcessOuterClass.ConnectRequest request = ProcessOuterClass.ConnectRequest.newBuilder()
                .setProcess(selector(pid))
                .build();
        transport.serverStreamingUntil(endpoint, SERVICE, "Connect", request,
                ProcessOuterClass.ConnectResponse.parser(), deadline, response -> true);
    }

    public List<ProcessOuterClass.ConnectResponse> pollOutput(
            E2bConnectRpcTransport.Endpoint endpoint, int pid, Instant deadline
    ) {
        ProcessOuterClass.ConnectRequest request = ProcessOuterClass.ConnectRequest.newBuilder()
                .setProcess(selector(pid)).build();
        return transport.pollStream(endpoint, SERVICE, "Connect", request, ProcessOuterClass.ConnectResponse.parser(),
                deadline, response -> response.getEvent().hasEnd());
    }

    public ProcessOuterClass.UpdateResponse resize(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            int columns,
            int rows,
            Instant deadline
    ) {
        ProcessOuterClass.UpdateRequest request = ProcessOuterClass.UpdateRequest.newBuilder()
                .setProcess(selector(pid))
                .setPty(pty(columns, rows))
                .build();
        return transport.unary(endpoint, SERVICE, "Update", request,
                ProcessOuterClass.UpdateResponse.parser(), deadline);
    }

    public ProcessOuterClass.SendInputResponse sendInput(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            byte[] bytes,
            boolean pty,
            Instant deadline
    ) {
        Objects.requireNonNull(bytes, "bytes must not be null");
        ProcessOuterClass.ProcessInput.Builder input = ProcessOuterClass.ProcessInput.newBuilder();
        if (pty) {
            input.setPty(ByteString.copyFrom(bytes));
        } else {
            input.setStdin(ByteString.copyFrom(bytes));
        }
        ProcessOuterClass.SendInputRequest request = ProcessOuterClass.SendInputRequest.newBuilder()
                .setProcess(selector(pid))
                .setInput(input)
                .build();
        return transport.unary(endpoint, SERVICE, "SendInput", request,
                ProcessOuterClass.SendInputResponse.parser(), deadline);
    }

    public ProcessOuterClass.StreamInputResponse streamInput(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            List<byte[]> chunks,
            boolean pty,
            Instant deadline
    ) {
        Objects.requireNonNull(chunks, "chunks must not be null");
        List<ProcessOuterClass.StreamInputRequest> requests = new java.util.ArrayList<>();
        requests.add(ProcessOuterClass.StreamInputRequest.newBuilder()
                .setStart(ProcessOuterClass.StreamInputRequest.StartEvent.newBuilder().setProcess(selector(pid)))
                .build());
        for (byte[] chunk : chunks) {
            Objects.requireNonNull(chunk, "chunks must not contain null");
            ProcessOuterClass.ProcessInput.Builder input = ProcessOuterClass.ProcessInput.newBuilder();
            if (pty) {
                input.setPty(ByteString.copyFrom(chunk));
            } else {
                input.setStdin(ByteString.copyFrom(chunk));
            }
            requests.add(ProcessOuterClass.StreamInputRequest.newBuilder()
                    .setData(ProcessOuterClass.StreamInputRequest.DataEvent.newBuilder().setInput(input))
                    .build());
        }
        return transport.clientStreaming(endpoint, SERVICE, "StreamInput", requests,
                ProcessOuterClass.StreamInputResponse.parser(), deadline);
    }

    public ProcessOuterClass.SendSignalResponse sendSignal(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            ProcessOuterClass.Signal signal,
            Instant deadline
    ) {
        ProcessOuterClass.SendSignalRequest request = ProcessOuterClass.SendSignalRequest.newBuilder()
                .setProcess(selector(pid))
                .setSignal(Objects.requireNonNull(signal, "signal must not be null"))
                .build();
        return transport.unary(endpoint, SERVICE, "SendSignal", request,
                ProcessOuterClass.SendSignalResponse.parser(), deadline);
    }

    public ProcessOuterClass.CloseStdinResponse closeStdin(
            E2bConnectRpcTransport.Endpoint endpoint,
            int pid,
            Instant deadline
    ) {
        ProcessOuterClass.CloseStdinRequest request = ProcessOuterClass.CloseStdinRequest.newBuilder()
                .setProcess(selector(pid))
                .build();
        return transport.unary(endpoint, SERVICE, "CloseStdin", request,
                ProcessOuterClass.CloseStdinResponse.parser(), deadline);
    }

    private static ProcessOuterClass.ProcessSelector selector(int pid) {
        if (pid <= 0) {
            throw new IllegalArgumentException("pid must be positive");
        }
        return ProcessOuterClass.ProcessSelector.newBuilder().setPid(pid).build();
    }

    private static ProcessOuterClass.PTY pty(int columns, int rows) {
        if (columns <= 0 || rows <= 0) {
            throw new IllegalArgumentException("PTY dimensions must be positive");
        }
        return ProcessOuterClass.PTY.newBuilder()
                .setSize(ProcessOuterClass.PTY.Size.newBuilder().setCols(columns).setRows(rows))
                .build();
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
