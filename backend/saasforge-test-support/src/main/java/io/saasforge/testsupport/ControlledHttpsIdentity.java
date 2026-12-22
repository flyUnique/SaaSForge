package io.saasforge.testsupport;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Comparator;
import java.util.List;

/** A temporary, explicitly trusted test identity; never changes the JVM or operating-system trust store. */
public final class ControlledHttpsIdentity implements AutoCloseable {
    public static final String PASSWORD = "synthetic-test-store";
    private final Path directory;
    private final Path store;
    private final SSLContext ssl;
    private ControlledHttpsIdentity(Path directory, Path store, SSLContext ssl) { this.directory=directory; this.store=store; this.ssl=ssl; }
    public static ControlledHttpsIdentity create(List<String> dnsNames) {
        try {
            if (dnsNames.isEmpty() || dnsNames.stream().anyMatch(name -> !name.matches("[a-z0-9.-]{1,253}"))) throw new IllegalArgumentException();
            Path directory=Files.createTempDirectory("saasforge-https-test-"); Path store=directory.resolve("identity.p12");
            String san="SAN=ip:127.0.0.1,"+dnsNames.stream().map(name->"dns:"+name).collect(java.util.stream.Collectors.joining(","));
            var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-alias","test",
                    "-keyalg","RSA","-storetype","PKCS12","-keystore",store.toString(),"-storepass",PASSWORD,"-keypass",PASSWORD,
                    "-dname","CN="+dnsNames.getFirst(),"-ext",san,"-validity","1").redirectErrorStream(true).redirectOutput(directory.resolve("keytool.log").toFile()).start();
            if (!process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS) || process.exitValue()!=0) { process.destroyForcibly(); throw new IllegalStateException(); }
            var keys=KeyStore.getInstance("PKCS12"); try(var input=Files.newInputStream(store)) { keys.load(input,PASSWORD.toCharArray()); }
            var managers=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); managers.init(keys,PASSWORD.toCharArray());
            var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); trust.init(keys);
            var ssl=SSLContext.getInstance("TLS"); ssl.init(managers.getKeyManagers(),trust.getTrustManagers(),null);
            return new ControlledHttpsIdentity(directory,store,ssl);
        } catch(Exception failure) { throw new IllegalStateException("CONTROLLED_HTTPS_IDENTITY_UNAVAILABLE"); }
    }
    public Path keyStorePath() { return store; }
    public SSLContext sslContext() { return ssl; }
    @Override public void close() {
        try(var paths=Files.walk(directory)) { for(var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); }
        catch(Exception failure) { throw new IllegalStateException("CONTROLLED_HTTPS_IDENTITY_CLEANUP_FAILED"); }
    }
}
