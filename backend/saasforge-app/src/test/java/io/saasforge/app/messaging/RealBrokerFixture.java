package io.saasforge.app.messaging;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Dedicated local real Brokers; restart preserves the same container and message store. */
final class RealBrokerFixture implements AutoCloseable {
    private static final String COMPACT_JVM_OPTIONS = " -XX:ActiveProcessorCount=1"
            + " -XX:MaxMetaspaceSize=96m -XX:ReservedCodeCacheSize=32m -Xss512k";
    private final String broker;
    private final Network network;
    private GenericContainer<?> nameserver;
    private GenericContainer<?> server;
    private Integer initialKafkaPort;
    private final boolean compactResourceBudget;
    private final String saslPassword;
    private final Tls tls;
    private final RocketAcl rocketAcl;

    RealBrokerFixture(String broker) throws IOException, InterruptedException {
        this(broker, null);
    }

    RealBrokerFixture(String broker, Integer initialKafkaPort) throws IOException, InterruptedException {
        this(broker, initialKafkaPort, false, null, null, null);
    }

    static RealBrokerFixture concurrentCluster(String broker) throws IOException, InterruptedException {
        return new RealBrokerFixture(broker, null, true, null, null, null);
    }

    static RealBrokerFixture authenticatedKafka(String password) throws IOException, InterruptedException {
        return new RealBrokerFixture("kafka", null, true, password, null, null);
    }

    static RealBrokerFixture tlsKafka(byte[] keyStore, String password) throws IOException, InterruptedException {
        return new RealBrokerFixture("kafka", null, true, null, new Tls(keyStore, password), null);
    }

    static RealBrokerFixture authenticatedRocketMq(String accessKey, String secret) throws IOException, InterruptedException {
        return new RealBrokerFixture("rocketmq", null, true, null, null,
                new RocketAcl(accessKey, secret, java.util.UUID.randomUUID().toString()));
    }

    private record Tls(byte[] keyStore, String password) { }
    private record RocketAcl(String accessKey, String secret, String adminSecret) { }

    private RealBrokerFixture(String broker, Integer initialKafkaPort, boolean compactResourceBudget, String saslPassword, Tls tls,
            RocketAcl rocketAcl)
            throws IOException, InterruptedException {
        this.broker = broker;
        this.initialKafkaPort = initialKafkaPort;
        this.compactResourceBudget = compactResourceBudget;
        this.saslPassword = saslPassword;
        this.tls = tls;
        this.rocketAcl = rocketAcl;
        network = Network.newNetwork();
        try {
            startOwnedContainers();
        } catch (IOException | InterruptedException | RuntimeException failure) {
            try {
                close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private void startOwnedContainers() throws IOException, InterruptedException {
        if (!"kafka".equals(broker)) {
            nameserver = new GenericContainer<>("apache/rocketmq:5.3.2")
                    .withNetwork(network).withNetworkAliases("nameserver").withExposedPorts(9876)
                    .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                            new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(9876))))
                    .withEnv("JAVA_OPT_EXT", compactResourceBudget
                            ? "-Xms16m -Xmx32m -Xmn8m -XX:-UseConcMarkSweepGC -XX:+UseSerialGC" + COMPACT_JVM_OPTIONS
                            : "-Xms64m -Xmx128m -Xmn32m")
                    .withCommand("sh", "mqnamesrv")
                    .waitingFor(Wait.forLogMessage(".*The Name Server boot success.*", 1));
            nameserver.start();
        }
        for (int attempt = 0; attempt < 5; attempt++) {
            java.util.List<Integer> requestedPorts = java.util.List.of();
            try {
                if ("kafka".equals(broker)) {
                    nameserver = null;
                    int port = nextKafkaPort();
                    requestedPorts = java.util.List.of(port);
                    server = new GenericContainer<>("apache/kafka:3.9.0")
                            .withNetwork(network)
                            .withExposedPorts(9094)
                            .withEnv(Map.ofEntries(
                                    Map.entry("KAFKA_NODE_ID", "1"),
                                    Map.entry("KAFKA_PROCESS_ROLES", "broker,controller"),
                                    Map.entry("KAFKA_LISTENERS", "INTERNAL://:9092,EXTERNAL://:9094,CONTROLLER://:9093"),
                                    Map.entry("KAFKA_ADVERTISED_LISTENERS", "INTERNAL://localhost:9092,EXTERNAL://127.0.0.1:" + port),
                                    Map.entry("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT"),
                                    Map.entry("KAFKA_INTER_BROKER_LISTENER_NAME", "INTERNAL"),
                                    Map.entry("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:9093"),
                                    Map.entry("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER"),
                                    Map.entry("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1"),
                                    Map.entry("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0"),
                                    Map.entry("KAFKA_NUM_PARTITIONS", "1"),
                                    Map.entry("KAFKA_HEAP_OPTS", compactResourceBudget
                                            ? "-Xms64m -Xmx128m" + COMPACT_JVM_OPTIONS : "-Xms256m -Xmx512m")))
                            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                                    new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", port), new ExposedPort(9094))))
                            .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1))
                            .withStartupTimeout(Duration.ofMinutes(2));
                    if (compactResourceBudget) {
                        server.withEnv("KAFKA_JVM_PERFORMANCE_OPTS", "-server -XX:+UseSerialGC")
                                .withEnv("KAFKA_LOG_CLEANER_DEDUPE_BUFFER_SIZE", "16777216")
                                .withEnv("KAFKA_OFFSETS_TOPIC_NUM_PARTITIONS", "1")
                                .withEnv("KAFKA_NUM_NETWORK_THREADS", "2")
                                .withEnv("KAFKA_NUM_IO_THREADS", "2");
                    }
                    if (saslPassword != null) configureKafkaSasl();
                    if (tls != null) configureKafkaTls(port);
                    server.start();
                    if (saslPassword != null) createScramUser();
                } else {
                    int port = availableBrokerPort(nameserver.getMappedPort(9876));
                    requestedPorts = java.util.List.of(port, port - 2);
                    String configuration = "brokerClusterName=AcceptanceCluster\nbrokerName=acceptance-broker\nbrokerId=0\n"
                            + "brokerIP1=127.0.0.1\nlistenPort=" + port + "\n"
                            + "namesrvAddr=nameserver:9876\nautoCreateTopicEnable=true\nautoCreateSubscriptionGroup=true\n"
                            + "brokerRole=ASYNC_MASTER\nflushDiskType=SYNC_FLUSH\n"
                            + (compactResourceBudget ? "mappedFileSizeCommitLog=16777216\n"
                                    + "mappedFileSizeConsumeQueue=300000\nmaxHashSlotNum=10000\nmaxIndexNum=100000\n" : "")
                            + (rocketAcl == null ? "" : "aclEnable=true\n");
                    server = new GenericContainer<>("apache/rocketmq:5.3.2")
                            .withNetwork(network).withExposedPorts(port, port - 2)
                            .withEnv("JAVA_OPT_EXT", compactResourceBudget
                                    ? "-Xms64m -Xmx128m -Xmn32m -XX:MaxDirectMemorySize=128m"
                                            + " -XX:-UseG1GC -XX:+UseSerialGC -XX:-AlwaysPreTouch" + COMPACT_JVM_OPTIONS
                                    : "-Xms256m -Xmx512m -Xmn128m -XX:MaxDirectMemorySize=256m")
                            .withCopyToContainer(Transferable.of(configuration.getBytes(StandardCharsets.UTF_8), 0644), "/tmp/acceptance.conf")
                            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                                    new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", port), new ExposedPort(port)),
                                    new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", port - 2), new ExposedPort(port - 2))))
                            .withCommand("sh", "mqbroker", "-c", "/tmp/acceptance.conf")
                            .waitingFor(Wait.forLogMessage(".*The broker.*boot success.*", 1))
                            .withStartupTimeout(Duration.ofMinutes(2));
                    if (rocketAcl != null) configureRocketAcl();
                    server.start();
                }
                return;
            } catch (org.testcontainers.containers.ContainerLaunchException failure) {
                boolean collision;
                try { collision = dockerPortCollision(failure) || allocatedElsewhere(requestedPorts); }
                catch (RuntimeException inspection) { failure.addSuppressed(inspection); throw failure; }
                if (!collision || attempt == 4) throw failure;
                // Nothing has been admitted: close only our failed container and select new ports.
                try { server.close(); }
                catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); throw failure; }
                server = null;
            }
        }
        throw new IllegalStateException("Broker port allocation attempts exhausted");
    }

    private void configureRocketAcl() {
        String accounts = """
                accounts:
                  - accessKey: fixture-admin
                    secretKey: "%s"
                    admin: true
                  - accessKey: "%s"
                    secretKey: "%s"
                    admin: false
                    defaultTopicPerm: PUB|SUB
                    defaultGroupPerm: SUB
                """.formatted(rocketAcl.adminSecret(), rocketAcl.accessKey(), rocketAcl.secret());
        server.withCopyToContainer(Transferable.of(accounts.getBytes(StandardCharsets.UTF_8), 0644),
                "/home/rocketmq/rocketmq-5.3.2/conf/plain_acl.yml");
    }

    private void configureKafkaTls(int hostPort) {
        server.withEnv("KAFKA_LISTENERS", "INTERNAL://:9092,SSL://:9094,CONTROLLER://:9093")
                .withEnv("KAFKA_ADVERTISED_LISTENERS", "INTERNAL://localhost:9092,SSL://127.0.0.1:" + hostPort)
                .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "INTERNAL:PLAINTEXT,SSL:SSL,CONTROLLER:PLAINTEXT")
                .withEnv("KAFKA_SSL_KEYSTORE_TYPE", "PKCS12")
                .withEnv("KAFKA_SSL_KEYSTORE_FILENAME", "fixture.p12")
                .withEnv("KAFKA_SSL_KEYSTORE_CREDENTIALS", "fixture.pass")
                .withEnv("KAFKA_SSL_KEY_CREDENTIALS", "fixture.pass")
                .withCopyToContainer(Transferable.of(tls.keyStore(), 0644), "/etc/kafka/secrets/fixture.p12")
                .withCopyToContainer(Transferable.of(tls.password().getBytes(StandardCharsets.UTF_8), 0644),
                        "/etc/kafka/secrets/fixture.pass");
    }

    private void configureKafkaSasl() {
        server.withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "INTERNAL:PLAINTEXT,EXTERNAL:SASL_PLAINTEXT,CONTROLLER:PLAINTEXT")
                .withEnv("KAFKA_LISTENER_NAME_EXTERNAL_SASL_ENABLED_MECHANISMS", "PLAIN,SCRAM-SHA-256,SCRAM-SHA-512")
                .withEnv("KAFKA_LISTENER_NAME_EXTERNAL_PLAIN_SASL_JAAS_CONFIG",
                        "org.apache.kafka.common.security.plain.PlainLoginModule required user_fixture=\"" + saslPassword + "\";")
                .withEnv("KAFKA_LISTENER_NAME_EXTERNAL_SCRAM___SHA___256_SASL_JAAS_CONFIG",
                        "org.apache.kafka.common.security.scram.ScramLoginModule required;")
                .withEnv("KAFKA_LISTENER_NAME_EXTERNAL_SCRAM___SHA___512_SASL_JAAS_CONFIG",
                        "org.apache.kafka.common.security.scram.ScramLoginModule required;");
    }

    private void createScramUser() throws IOException, InterruptedException {
        for (String mechanism : java.util.List.of("SCRAM-SHA-256", "SCRAM-SHA-512")) {
            var result = server.execInContainer("/opt/kafka/bin/kafka-configs.sh", "--bootstrap-server", "localhost:9092",
                    "--alter", "--add-config", mechanism + "=[iterations=4096,password=" + saslPassword + "]",
                    "--entity-type", "users", "--entity-name", "fixture");
            requireSuccess(result.getExitCode(), (result.getStdout() + result.getStderr()).replace(saslPassword, "[REDACTED]"));
        }
    }

    void createTopic(String topic) throws IOException, InterruptedException {
        if (!"kafka".equals(broker)) {
            var hook = rocketAcl == null ? null : new org.apache.rocketmq.acl.common.AclClientRPCHook(
                    new org.apache.rocketmq.acl.common.SessionCredentials("fixture-admin", rocketAcl.adminSecret()));
            var creator = new org.apache.rocketmq.client.producer.DefaultMQProducer("fixture-topic-creator", hook);
            creator.setNamesrvAddr(address());
            creator.setInstanceName("topic-" + java.util.UUID.randomUUID());
            creator.setVipChannelEnabled(false);
            try {
                creator.start();
                var config = new org.apache.rocketmq.common.TopicConfig(topic, 1, 1);
                var api = creator.getDefaultMQProducerImpl().getMqClientFactory().getMQClientAPIImpl();
                api.createTopic("127.0.0.1:" + server.getMappedPort(server.getExposedPorts().getFirst()), "TBW102", config, 3000);
                if (rocketAcl != null) {
                    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30))
                            .ignoreExceptionsMatching(failure -> failure instanceof org.apache.rocketmq.client.exception.MQClientException
                                    || failure instanceof org.apache.rocketmq.remoting.exception.RemotingException)
                            .untilAsserted(() -> org.assertj.core.api.Assertions.assertThat(
                                    api.getTopicRouteInfoFromNameServer(topic, 3000).getBrokerDatas()).isNotEmpty());
                }
            } catch (org.apache.rocketmq.client.exception.MQClientException
                    | org.apache.rocketmq.client.exception.MQBrokerException
                    | org.apache.rocketmq.remoting.exception.RemotingException failure) {
                throw new IOException("Owned RocketMQ topic creation failed", failure);
            } finally {
                creator.shutdown();
            }
            return;
        }
        var created = server.execInContainer("/opt/kafka/bin/kafka-topics.sh", "--bootstrap-server", "localhost:9092",
                "--create", "--topic", topic, "--partitions", "1", "--replication-factor", "1");
        requireSuccess(created.getExitCode(), created.getStdout() + created.getStderr());
    }

    long establishedRocketConnections() throws IOException, InterruptedException {
        return establishedConnections(server);
    }

    long establishedRocketNameServerConnections() throws IOException, InterruptedException {
        // Cluster registration and local NameServer RPCs are independent of the host-side probe.
        var fixturePeers = new HashSet<String>();
        for (var container : List.of(nameserver, server)) {
            for (var endpoint : container.getContainerInfo().getNetworkSettings().getNetworks().values()) {
                String ip = endpoint.getIpAddress();
                if (ip == null || ip.isBlank()) { continue; }
                byte[] bytes = InetAddress.getByName(ip).getAddress();
                if (bytes.length != 4) { continue; }
                String ipv4 = HexFormat.of().withUpperCase().formatHex(new byte[] {bytes[3], bytes[2], bytes[1], bytes[0]});
                fixturePeers.add(ipv4);
                fixturePeers.add("0000000000000000FFFF0000" + ipv4);
            }
        }
        return establishedConnections(nameserver, fixturePeers);
    }

    private static long establishedConnections(GenericContainer<?> container) throws IOException, InterruptedException {
        return establishedConnections(container, Set.of());
    }

    private static long establishedConnections(GenericContainer<?> container, Set<String> fixturePeers)
            throws IOException, InterruptedException {
        var result = container.execInContainer("cat", "/proc/net/tcp", "/proc/net/tcp6");
        requireSuccess(result.getExitCode(), result.getStderr());
        var ports = container.getExposedPorts().stream().map(port -> "%04X".formatted(port)).toList();
        return result.getStdout().lines().map(String::trim).map(line -> line.split("\\s+"))
                .filter(fields -> fields.length > 3 && "01".equals(fields[3])
                        && !fixturePeers.contains(fields[2].substring(0, fields[2].indexOf(':')))
                        && ports.stream().anyMatch(port -> fields[1].endsWith(":" + port))).count();
    }

    String address() {
        return "127.0.0.1:" + ("kafka".equals(broker) ? server.getMappedPort(9094) : nameserver.getMappedPort(9876));
    }

    /** Read-only Broker checkpoint observation, independent of the consume-log table. */
    long committedOffset(String group,String topic) {
        try {
            if ("kafka".equals(broker)) {
                var admin=org.apache.kafka.clients.admin.Admin.create(Map.<String,Object>of("bootstrap.servers",address(),"request.timeout.ms",3000,"default.api.timeout.ms",5000));
                try {
                    return admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(5,java.util.concurrent.TimeUnit.SECONDS)
                            .entrySet().stream().filter(entry -> entry.getKey().topic().equals(topic)).mapToLong(entry -> entry.getValue().offset()).sum();
                } finally { admin.close(Duration.ZERO); }
            }
            var observer=new org.apache.rocketmq.client.producer.DefaultMQProducer("offset-observer");
            observer.setNamesrvAddr(address());observer.setInstanceName("offset-"+java.util.UUID.randomUUID());observer.setVipChannelEnabled(false);
            try {
                observer.start();var api=observer.getDefaultMQProducerImpl().getMqClientFactory().getMQClientAPIImpl();
                var route=api.getTopicRouteInfoFromNameServer(topic,3000);
                var address=route.getBrokerDatas().getFirst().getBrokerAddrs().get(0L);
                var request=new org.apache.rocketmq.remoting.protocol.header.QueryConsumerOffsetRequestHeader();
                request.setConsumerGroup(group);request.setTopic(topic);request.setQueueId(0);
                return api.queryConsumerOffset(address,request,3000);
            } finally { observer.shutdown(); }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();throw new AssertionError("Broker checkpoint observation interrupted",interrupted);
        } catch (Exception failure) { throw new AssertionError("Broker checkpoint not yet available",failure); }
    }

    void pause() {
        server.getDockerClient().pauseContainerCmd(server.getContainerId()).exec();
    }

    void resume() {
        if (Boolean.TRUE.equals(server.getDockerClient().inspectContainerCmd(server.getContainerId()).exec().getState().getPaused())) {
            server.getDockerClient().unpauseContainerCmd(server.getContainerId()).exec();
        }
    }

    void restart() {
        resume();
        server.getDockerClient().restartContainerCmd(server.getContainerId()).withTimeout(10).exec();
        if (!"kafka".equals(broker)) {
            var observer = new org.apache.rocketmq.client.producer.DefaultMQProducer("fixture-restart-observer");
            observer.setNamesrvAddr(address());
            observer.setInstanceName("restart-" + java.util.UUID.randomUUID());
            observer.setVipChannelEnabled(false);
            try {
                observer.start();
                var api = observer.getDefaultMQProducerImpl().getMqClientFactory().getMQClientAPIImpl();
                String brokerAddress = "127.0.0.1:" + server.getMappedPort(server.getExposedPorts().getFirst());
                org.awaitility.Awaitility.await().atMost(Duration.ofMinutes(2))
                        .ignoreExceptionsMatching(failure -> failure instanceof org.apache.rocketmq.remoting.exception.RemotingException
                                || failure instanceof org.apache.rocketmq.client.exception.MQBrokerException)
                        .untilAsserted(() -> org.assertj.core.api.Assertions.assertThat(
                                api.getBrokerRuntimeInfo(brokerAddress, 3000).getTable()).isNotEmpty());
            } catch (org.apache.rocketmq.client.exception.MQClientException failure) {
                throw new IllegalStateException("Owned RocketMQ restart observation failed", failure);
            } finally {
                observer.shutdown();
            }
        }
    }

    String logs() {
        return server.getLogs();
    }

    String nativeLogs() throws IOException, InterruptedException {
        if (nameserver == null) return "";
        var brokerLogs = server.execInContainer("sh", "-c",
                "tail -n 500 ~/logs/rocketmqlogs/broker.log ~/logs/rocketmqlogs/store.log");
        var nameServerLogs = nameserver.execInContainer("sh", "-c", "tail -n 300 ~/logs/rocketmqlogs/namesrv.log");
        return brokerLogs.getStdout() + brokerLogs.getStderr() + nameServerLogs.getStdout() + nameServerLogs.getStderr();
    }

    String containerState() {
        return server.getDockerClient().inspectContainerCmd(server.getContainerId()).exec().getState().toString();
    }

    @Override
    public void close() {
        try {
            if (server != null) {
                if (server.isRunning()) {
                    resume();
                }
                server.close();
            }
        } finally {
            if (nameserver != null) {
                nameserver.close();
            }
            network.close();
        }
    }

    private boolean allocatedElsewhere(java.util.List<Integer> ports) {
        String owned = server.getContainerId();
        for (var container : server.getDockerClient().listContainersCmd().exec()) {
            if (java.util.Objects.equals(owned, container.getId()) || container.getPorts() == null) continue;
            for (var mapping : container.getPorts()) {
                if ("tcp".equals(mapping.getType()) && mapping.getPublicPort() != null && ports.contains(mapping.getPublicPort())) return true;
            }
        }
        return false;
    }

    private static boolean dockerPortCollision(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof com.github.dockerjava.api.exception.InternalServerErrorException
                    && cause.getMessage() != null && cause.getMessage().contains("port is already allocated")) {
                return true;
            }
        }
        return false;
    }

    private int nextKafkaPort() throws IOException {
        if (initialKafkaPort == null) return availablePort();
        int port = initialKafkaPort;
        initialKafkaPort = null;
        return port;
    }

    private static int availablePort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static int availableBrokerPort(int nameserverPort) throws IOException {
        var loopback = InetAddress.getByName("127.0.0.1");
        for (int attempt = 0; attempt < 30; attempt++) {
            try (var brokerSocket = new ServerSocket(0, 1, loopback)) {
                int port = brokerSocket.getLocalPort();
                // Docker Desktop can overlap a wildcard-published port with an explicit loopback binding.
                if (port > 1026 && port != nameserverPort && port - 2 != nameserverPort) {
                    try (var vipSocket = new ServerSocket(port - 2, 1, loopback)) {
                        return port;
                    } catch (IOException occupied) {
                        // Retry only selecting this fixture's two explicitly published ports.
                    }
                }
            }
        }
        throw new IOException("could not reserve a RocketMQ Broker/VIP port pair");
    }

    private static void requireSuccess(int code, String output) {
        if (code != 0) {
            throw new IllegalStateException("Broker topic creation failed: " + output);
        }
    }
}
