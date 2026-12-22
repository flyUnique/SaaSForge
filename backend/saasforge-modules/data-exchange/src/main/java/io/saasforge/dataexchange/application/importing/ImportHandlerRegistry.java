package io.saasforge.dataexchange.application.importing;

import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ImportHandlerRegistry {

    private final Map<String, ImportHandler> handlers;

    public ImportHandlerRegistry(Collection<ImportHandler> handlers) {
        Map<String, ImportHandler> registered = new LinkedHashMap<>();
        if (handlers != null) {
            handlers.forEach(handler -> {
                Objects.requireNonNull(handler, "import handler must not be null");
                String code = requireCode(handler.handlerCode());
                requireContractVersion(handler.contractVersion());
                if (registered.putIfAbsent(code, handler) != null) {
                    throw new IllegalArgumentException("duplicate import handler: " + code);
                }
            });
        }
        this.handlers = Map.copyOf(registered);
    }

    public Optional<ImportHandler> find(String handlerCode) {
        if (handlerCode == null || handlerCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlers.get(handlerCode));
    }

    public java.util.List<Descriptor> descriptors() {
        return handlers.values().stream().sorted(java.util.Comparator.comparing(ImportHandler::handlerCode))
                .map(handler -> new Descriptor(handler.handlerCode(), java.util.Set.copyOf(handler.supportedCommitModes())))
                .toList();
    }

    public record Descriptor(String handlerCode,
                             java.util.Set<io.saasforge.dataexchange.domain.template.ImportCommitMode> supportedCommitModes) {
    }

    public String contractDigest(String handlerCode) {
        var handler = find(handlerCode).orElseThrow(() -> DataExchangeJobException.permanent(
                "EXCHANGE_IMPORT_HANDLER_UNAVAILABLE", "import handler is unavailable"));
        String version = requireContractVersion(handler.contractVersion());
        var modes = handler.supportedCommitModes().stream().map(Enum::name).sorted().toList();
        return io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(
                "exchange-import-handler-contract-v1", handler.handlerCode(), version, modes);
    }

    private static String requireContractVersion(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > 128)
            throw new IllegalArgumentException("import handler contract version must be bounded and trimmed");
        return value;
    }

    public ImportHandler requireCompatible(ExchangeTemplateVersion version) {
        Objects.requireNonNull(version, "version must not be null");
        ImportHandler handler = find(version.importHandlerCode())
                .orElseThrow(() -> DataExchangeJobException.permanent(
                        "EXCHANGE_IMPORT_HANDLER_UNAVAILABLE",
                        "import handler is unavailable"
                ));
        if (!handler.supportedCommitModes().contains(version.importCommitMode())) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_COMMIT_MODE_UNSUPPORTED",
                    "import commit mode is not supported by handler"
            );
        }
        return handler;
    }

    private static String requireCode(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException("import handler code must be non-blank and trimmed");
        }
        return value;
    }
}
