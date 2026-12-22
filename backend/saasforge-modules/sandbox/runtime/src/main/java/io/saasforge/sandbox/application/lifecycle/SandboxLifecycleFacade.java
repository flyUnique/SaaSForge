package io.saasforge.sandbox.application.lifecycle;

import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxInstanceView;

import java.time.Duration;

public interface SandboxLifecycleFacade {

    SandboxInstanceView createAndWait(CreateSandboxCommand command, Duration waitTimeout);

    SandboxInstanceView renewAndWait(RenewSandboxCommand command, Duration waitTimeout);

    SandboxInstanceView pauseAndWait(PauseSandboxCommand command, Duration waitTimeout);

    SandboxInstanceView resumeAndWait(ResumeSandboxCommand command, Duration waitTimeout);

    SandboxInstanceView terminateAndWait(RequestSandboxTerminateCommand command, Duration waitTimeout);

    SandboxInstanceView inspect(InspectSandboxCommand command);
}
