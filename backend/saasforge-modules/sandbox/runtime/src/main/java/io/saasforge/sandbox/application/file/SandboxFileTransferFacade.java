package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.port.SandboxInlineInputWrite;

import java.time.Duration;

public interface SandboxFileTransferFacade {

    SandboxFileStatResult statFile(StatSandboxFileCommand command);

    SandboxFileReadResult readFile(ReadSandboxFileCommand command);

    default SandboxFileReadResult readAcceptedFile(ReadSandboxFileCommand command) {
        throw new UnsupportedOperationException("Sandbox accepted file recovery is unavailable");
    }

    SandboxFileWriteResult writeFile(WriteSandboxFileCommand command);

    default SandboxFileWriteResult writeInlineInput(SandboxInlineInputWrite input, Duration waitTimeout) {
        throw new UnsupportedOperationException("Sandbox managed input transfer is unavailable");
    }
}
