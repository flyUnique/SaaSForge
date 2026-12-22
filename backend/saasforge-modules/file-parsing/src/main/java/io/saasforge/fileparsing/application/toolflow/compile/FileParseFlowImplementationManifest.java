package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.expression.application.ExpressionImplementationDigests;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import java.util.Map;
import java.util.TreeMap;

/** Complete artifact hashes reuse the expression-owned hashing utility, including executable nested jars. */
public final class FileParseFlowImplementationManifest {
    private FileParseFlowImplementationManifest() { }
    public static ExpressionImplementationManifest complete(ExpressionImplementationManifest expression) {
        return complete(expression, Map.of(), Map.of(), Map.of());
    }
    /** Native registries supply actual provider/plugin SDK classes and already hashed configuration, never transport secrets. */
    public static ExpressionImplementationManifest complete(ExpressionImplementationManifest expression,
            Map<String, Class<?>> nativeCode, Map<String, Class<?>> nativeAlgorithms, Map<String, String> nativeConfiguration) {
        var code = new TreeMap<>(expression.codeArtifacts());
        merge(code, Builtins.CODE); merge(code, hashes(nativeCode));
        var algorithms = new TreeMap<>(expression.algorithmDependencies());
        merge(algorithms, Builtins.ALGORITHMS); merge(algorithms, hashes(nativeAlgorithms));
        var configuration = new TreeMap<>(expression.configuration()); merge(configuration, nativeConfiguration);
        return new ExpressionImplementationManifest(code, algorithms, configuration);
    }
    /** Bootstrap metadata for the actually registered engine implementations, including extensions with overlapping component names. */
    public static ExpressionImplementationManifest registeredProviders(java.util.Collection<io.saasforge.expression.model.ExpressionProviderDescriptor> providers) {
        var code=new TreeMap<>(Builtins.CODE);var algorithms=new TreeMap<>(Builtins.ALGORITHMS);var configuration=new TreeMap<String,String>();
        algorithms.put("java-runtime",NativeRuntime.JAVA);
        var coordinates=new java.util.HashSet<String>();
        for(var provider:providers) {
            var source=provider.coordinates();
            String identity=io.saasforge.common.crypto.Sha256Digests.framed(source.providerCode(),source.providerContractVersion(),source.dialectVersion());
            if(!coordinates.add(identity))throw new IllegalArgumentException("FLOW_IMPLEMENTATION_PROVIDER_DUPLICATE");
            var actual=provider.capabilities().implementation();
            actual.codeArtifacts().forEach((name,digest)->code.put(component("code",identity,name),digest));
            actual.algorithmDependencies().forEach((name,digest)->algorithms.put(component("algorithm",identity,name),digest));
            actual.configuration().forEach((name,digest)->configuration.put(component("configuration",identity,name),digest));
        }
        return new ExpressionImplementationManifest(code,algorithms,configuration);
    }
    private static String component(String kind,String provider,String name) {
        return "provider-"+kind+"-"+io.saasforge.common.crypto.Sha256Digests.framed(provider,name);
    }
    private static final class NativeRuntime {
        private static final String JAVA=ExpressionImplementationDigests.javaRuntime();
    }
    private static Map<String, String> hashes(Map<String, Class<?>> classes) {
        var result = new TreeMap<String, String>();
        classes.forEach((name, type) -> result.put(name, ExpressionImplementationDigests.artifact(type)));
        return Map.copyOf(result);
    }
    private static void merge(Map<String, String> target, Map<String, String> additions) {
        additions.forEach((name, digest) -> {
            String previous = target.putIfAbsent(name, digest);
            if (previous != null && !previous.equals(digest)) throw new IllegalArgumentException("FLOW_IMPLEMENTATION_COMPONENT_COLLISION");
        });
    }
    /** The runtime classpath is immutable for one application bootstrap; configuration remains explicitly scoped. */
    private static final class Builtins {
        private static final Map<String, String> CODE = hashes(Map.of(
                "file-parsing", FileParseFlowCompiler.class,
                "saasforge-common", io.saasforge.common.json.JsonContractSupport.class,
                "async-task", io.saasforge.asynctask.core.AsyncJob.class,
                "file", io.saasforge.file.application.FileApplicationService.class,
                "ocr", io.saasforge.ocr.application.NativeOcrRecognitionService.class,
                "ai", io.saasforge.ai.application.NativeAiModelTurnService.class));
        private static final Map<String, String> ALGORITHMS = hashes(Map.ofEntries(
                Map.entry("jackson-core", tools.jackson.core.json.JsonFactory.class),
                Map.entry("jackson-databind", tools.jackson.databind.json.JsonMapper.class),
                Map.entry("jackson-annotations", com.fasterxml.jackson.annotation.JsonTypeInfo.class),
                Map.entry("json-schema", com.networknt.schema.SchemaRegistry.class),
                Map.entry("pdfbox", org.apache.pdfbox.pdmodel.PDDocument.class),
                Map.entry("pdfbox-io", org.apache.pdfbox.io.RandomAccessRead.class),
                Map.entry("fontbox", org.apache.fontbox.FontBoxFont.class),
                Map.entry("spring-tx", org.springframework.transaction.support.TransactionTemplate.class),
                Map.entry("spring-jdbc", org.springframework.jdbc.core.JdbcTemplate.class),
                Map.entry("mybatis", org.apache.ibatis.session.SqlSession.class),
                Map.entry("mybatis-plus", com.baomidou.mybatisplus.core.mapper.BaseMapper.class)));
    }
}
