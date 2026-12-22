package io.saasforge.fileparsing.port;
import io.saasforge.fileparsing.core.delivery.FileParseTerminalJobReference;
import java.util.List;
/** Explicit APP technical scan. Every returned row carries its own trusted App/Tenant; never a default context. */
public interface FileParseTerminalJobRecoveryPort {
    List<FileParseTerminalJobReference> findPending(Long afterRequestId, int limit);
}
