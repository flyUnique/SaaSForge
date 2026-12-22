package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderEnrollment;
import io.saasforge.app.im.provider.ImProviderMultipart;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static io.saasforge.app.im.provider.east.EastImProtocol.INVALID_TARGET;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.east.EastImProtocol.NO_RECEIPT;
import static io.saasforge.app.im.provider.east.EastImProtocol.REJECTED;
import static io.saasforge.app.im.provider.east.EastImProtocol.TOKEN_UNAVAILABLE;
import static io.saasforge.app.im.provider.east.EastImProtocol.bytes;
import static io.saasforge.app.im.provider.east.EastImProtocol.value;

public final class WecomImProviderAdapter implements ImProviderAdapter, ImProviderEnrollment {
    private static final String ORIGIN = "https://qyapi.weixin.qq.com";
    private static final Set<String> MEDIA_HOSTS = Set.of("qyapi.weixin.qq.com", "wework.qpic.cn", "mmbiz.qpic.cn",
            "p.qpic.cn", "novac2c.cdn.weixin.qq.com");
    private static final int MAX_IMAGE_UPLOAD_BYTES = 2 * 1024 * 1024;
    private static final String AGENT_ID = "agent_id";
    static final String APP_SECRET = "app_secret";
    private static final String TOKEN = "token";
    private static final String ENCRYPT_KEY = "encrypt_key";
    private static final Pattern AGENT_NUMBER = Pattern.compile("[1-9][0-9]{0,9}");
    private final WecomBotSocket botSocket = new WecomBotSocket();
    private final WecomDeviceEnrollment enrollment;

    public WecomImProviderAdapter() {
        this(Clock.systemUTC());
    }

    public WecomImProviderAdapter(Clock clock) {
        enrollment = new WecomDeviceEnrollment(clock);
    }

    @Override
    public String id() {
        return "wecom";
    }

    @Override
    public List<Mode> modes() {
        return List.of(Mode.WEBHOOK, Mode.STREAM);
    }

    @Override
    public List<Field> fields(Mode mode) {
        if (mode == Mode.STREAM) {
            return List.of(new Field(APP_SECRET, "智能机器人 Secret", true, true));
        }
        return List.of(new Field(AGENT_ID, "应用 Agent ID", false, true),
                new Field(APP_SECRET, "应用 Secret", true, true),
                new Field(TOKEN, "回调 Token", true, true),
                new Field(ENCRYPT_KEY, "EncodingAESKey", true, true));
    }

    @Override
    public void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        botSocket.listen(config, transport, receiver);
    }

    @Override
    public Mode mode() {
        return Mode.STREAM;
    }

    @Override
    public Challenge start(Transport transport) {
        return enrollment.start(transport);
    }

    @Override
    public Status poll(String state, String pin, Transport transport) {
        return enrollment.poll(state, pin, transport);
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        String timestamp = request.query().getOrDefault("timestamp", "");
        String nonce = request.query().getOrDefault("nonce", "");
        String signature = request.query().getOrDefault("msg_signature", "");
        if (!EastImProtocol.id(config.accountId()) || agentId(config) < 1 || config.secret(TOKEN).isBlank()
                || !EastImProtocol.fresh(timestamp, request.receivedAt()) || nonce.isBlank()) {
            return Callback.deny();
        }
        try {
            byte[] key = Base64.getDecoder().decode(config.secret(ENCRYPT_KEY));
            if (key.length != 32) {
                return Callback.deny();
            }
            String encrypted = switch (request.method()) {
                case "GET" -> request.query().getOrDefault("echostr", "");
                case "POST" -> xml(request.body()).getOrDefault("Encrypt", "");
                default -> "";
            };
            if (encrypted.isBlank()) {
                return Callback.deny();
            }
            String[] fields = {config.secret(TOKEN), timestamp, nonce, encrypted};
            Arrays.sort(fields);
            byte[] expected = EastImProtocol.digest("SHA-1", bytes(String.join("", fields)));
            if (!EastImProtocol.equalsHex(signature, expected)) {
                return Callback.deny();
            }
            byte[] clear = EastImProtocol.decryptCbc(key, Arrays.copyOf(key, 16),
                    Base64.getDecoder().decode(encrypted), 32);
            if (clear.length < 20) {
                return Callback.deny();
            }
            int length = ByteBuffer.wrap(clear, 16, 4).getInt();
            if (length < 1 || length > clear.length - 20 || !MessageDigest.isEqual(bytes(config.accountId()),
                    Arrays.copyOfRange(clear, 20 + length, clear.length))) {
                return Callback.deny();
            }
            byte[] payload = Arrays.copyOfRange(clear, 20, 20 + length);
            if ("GET".equals(request.method())) {
                return new Callback(200, "text/plain", new String(payload, StandardCharsets.UTF_8), List.of());
            }
            Map<String, String> message = xml(payload);
            if (!"event".equals(message.get("MsgType")) && !config.setting(AGENT_ID).equals(message.get("AgentID"))) {
                return Callback.deny();
            }
            Inbound incoming = message(message);
            return new Callback(200, "text/plain", "success", incoming == null ? List.of() : List.of(incoming));
        } catch (GeneralSecurityException | IOException | IllegalArgumentException | SAXException invalid) {
            return Callback.deny();
        }
    }

    private static Inbound message(Map<String, String> message) {
        String type = message.getOrDefault("MsgType", "");
        if (!Set.of("text", "image", "file").contains(type)) {
            return null;
        }
        String sender = message.getOrDefault("FromUserName", "");
        String messageId = message.getOrDefault("MsgId", "");
        String group = message.getOrDefault("ChatId", "");
        if (!group.isEmpty() && !EastImProtocol.id(group)) {
            return null;
        }
        String chat = group.isEmpty() ? sender : group;
        ObjectNode address = JSON.createObjectNode().put("recipient", chat).put("group", !group.isEmpty());
        List<Attachment> attachments = List.of();
        if (!"text".equals(type)) {
            boolean image = "image".equals(type);
            var reference = JSON.createObjectNode();
            String mediaId = message.getOrDefault("MediaId", "");
            if (validMediaId(mediaId)) {
                reference.put("media_id", mediaId);
            } else if (image) {
                String picture = message.getOrDefault("PicUrl", "");
                if (picture.startsWith("http://")) { picture = "https://" + picture.substring(7); }
                URI uri = EastImProtocol.mediaUri(picture, MEDIA_HOSTS);
                if (uri == null) { return null; }
                reference.put("url", uri.toString());
            } else {
                return null;
            }
            String filename = ImProviderAttachments.filename(message.get("FileName"), image ? "image" : "file");
            attachments = List.of(new Attachment(reference, filename, "", 0, image));
        }
        return EastImProtocol.incoming(sender, chat, messageId, group.isEmpty() ? null : group,
                message.getOrDefault("Content", ""), address, attachments);
    }

    private static Map<String, String> xml(byte[] raw) throws IOException, SAXException {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var parser = factory.newDocumentBuilder();
            parser.setErrorHandler(new DefaultHandler());
            var root = parser.parse(new ByteArrayInputStream(raw)).getDocumentElement();
            if (!"xml".equals(root.getNodeName())) {
                throw new SAXException("IM_WECOM_XML_INVALID");
            }
            Map<String, String> values = new HashMap<>();
            for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node.getNodeType() == Node.ELEMENT_NODE
                        && values.putIfAbsent(node.getNodeName(), node.getTextContent()) != null) {
                    throw new SAXException("IM_WECOM_XML_INVALID");
                }
            }
            return values;
        } catch (ParserConfigurationException unavailable) {
            throw new IllegalStateException("IM_WECOM_XML_UNAVAILABLE");
        }
    }

    private static long agentId(Config config) {
        String id = config.setting(AGENT_ID);
        if (!AGENT_NUMBER.matcher(id).matches()) {
            return -1;
        }
        long number = Long.parseLong(id);
        return number <= 0xffff_ffffL ? number : -1;
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, Transport transport) {
        if (config.mode() == Mode.STREAM) {
            return botSocket.send(config, address, text, transport::beforeDelivery);
        }
        String recipient = value(address, "recipient");
        long agent = agentId(config);
        if (!validTarget(config, recipient, agent) || text.isBlank()) {
            return SendResult.rejected(INVALID_TARGET);
        }
        String token;
        try {
            token = accessToken(config, transport);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable(TOKEN_UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            return SendResult.retryable(TOKEN_UNAVAILABLE);
        }
        ObjectNode payload = JSON.createObjectNode().put("msgtype", "markdown");
        payload.putObject("markdown").put("content", text);
        return sendApplicationMessage(address, recipient, agent, token, payload, transport);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        if (config.mode() != Mode.WEBHOOK || !hasApplication(config)) { throw new InvalidAttachment(); }
        var reference = attachment.reference();
        String mediaId = value(reference, "media_id");
        if (validMediaId(mediaId)) {
            String token = accessToken(config, transport);
            URI endpoint = URI.create(ORIGIN + "/cgi-bin/media/get?access_token=" + EastImProtocol.query(token)
                    + "&media_id=" + EastImProtocol.query(mediaId));
            return EastImProtocol.downloadMedia(endpoint, Map.of(), MEDIA_HOSTS, attachment, maxBytes, transport);
        }
        URI picture = EastImProtocol.mediaUri(value(reference, "url"), MEDIA_HOSTS);
        if (!attachment.image() || picture == null) { throw new InvalidAttachment(); }
        return ImProviderAttachments.downloaded(transport.download(picture, Map.of(), maxBytes), attachment);
    }

    @Override
    public boolean supportsAttachmentSend(Mode mode) {
        return mode == Mode.WEBHOOK;
    }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String text, List<AttachmentData> attachments,
            String deliveryKey, Transport transport) {
        String recipient = value(address, "recipient");
        long agent = agentId(config);
        if (!supportsAttachmentSend(config.mode()) || !validTarget(config, recipient, agent)) {
            return SendResult.rejected(INVALID_TARGET);
        }
        if (attachments.size() != 1 || !text.isBlank()) {
            return SendResult.rejected("IM_PROVIDER_ATTACHMENT_COMBINATION_UNSUPPORTED");
        }
        var attachment = attachments.getFirst();
        boolean image = attachment.mime().startsWith("image/");
        if (attachment.size() <= 5 || image && (attachment.size() > MAX_IMAGE_UPLOAD_BYTES
                || !Set.of("image/png", "image/jpeg").contains(attachment.mime()))) {
            return SendResult.rejected("IM_PROVIDER_ATTACHMENT_INVALID");
        }
        String type = image ? "image" : "file";
        String token;
        String mediaId;
        try {
            token = accessToken(config, transport);
            var multipart = new ImProviderMultipart().file("media", attachment, true);
            URI upload = URI.create(ORIGIN + "/cgi-bin/media/upload?access_token=" + EastImProtocol.query(token)
                    + "&type=" + type);
            var response = transport.upload(upload, multipart.headers(), multipart.bytes());
            if (response.status() == 429 || response.status() >= 500) {
                return SendResult.retryable("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
            }
            JsonNode body = JSON.readTree(response.body());
            mediaId = value(body, "media_id");
            if (!EastImProtocol.success(response.status()) || body.path("errcode").asInt(-1) != 0 || !validMediaId(mediaId)) {
                return SendResult.rejected("IM_PROVIDER_ATTACHMENT_INVALID");
            }
        } catch (IllegalArgumentException invalid) {
            return SendResult.rejected("IM_PROVIDER_ATTACHMENT_INVALID");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
        } catch (IOException | JacksonException unavailable) {
            return SendResult.retryable("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
        }
        ObjectNode payload = JSON.createObjectNode().put("msgtype", type);
        payload.putObject(type).put("media_id", mediaId);
        return sendApplicationMessage(address, recipient, agent, token, payload, transport);
    }

    private static boolean validTarget(Config config, String recipient, long agent) {
        return EastImProtocol.id(recipient) && !"@all".equalsIgnoreCase(recipient) && agent > 0 && hasApplication(config);
    }

    private static boolean hasApplication(Config config) {
        return EastImProtocol.id(config.accountId()) && !config.secret(APP_SECRET).isBlank();
    }

    private static boolean validMediaId(String value) {
        return EastImProtocol.token(value) && !value.contains("://");
    }

    private static String accessToken(Config config, Transport transport) throws IOException, InterruptedException {
        URI uri = URI.create(ORIGIN + "/cgi-bin/gettoken?corpid=" + EastImProtocol.query(config.accountId())
                + "&corpsecret=" + EastImProtocol.query(config.secret(APP_SECRET)));
        var response = transport.exchange("GET", uri, Map.of(), new byte[0]);
        JsonNode body = JSON.readTree(response.body());
        String token = value(body, "access_token");
        if (!EastImProtocol.success(response.status()) || body.path("errcode").asInt(-1) != 0 || !EastImProtocol.token(token)) {
            throw new IOException(TOKEN_UNAVAILABLE);
        }
        return token;
    }

    private static SendResult sendApplicationMessage(JsonNode address, String recipient, long agent, String token,
            ObjectNode payload, Transport transport) {
        try {
            boolean group = address.path("group").asBoolean(false);
            String path = group ? "/cgi-bin/appchat/send" : "/cgi-bin/message/send";
            if (group) {
                payload.put("chatid", recipient);
            } else {
                payload.put("touser", recipient).put("agentid", agent);
            }
            var response = transport.send("POST", URI.create(ORIGIN + path + "?access_token="
                    + EastImProtocol.query(token)), JSON_HEADERS, JSON.writeValueAsBytes(payload));
            if (!EastImProtocol.success(response.status())) {
                return EastImProtocol.unexpectedDeliveryStatus(response.status());
            }
            JsonNode body = JSON.readTree(response.body());
            JsonNode code = body.path("errcode");
            if (!code.isIntegralNumber()) {
                return SendResult.unknown(NO_RECEIPT);
            }
            return code.longValue() != 0 || !value(body, "invaliduser").isBlank()
                    ? SendResult.rejected(REJECTED) : SendResult.accepted(receipt(body));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(NO_RECEIPT);
        } catch (IOException | JacksonException unavailable) {
            return SendResult.unknown(NO_RECEIPT);
        }
    }

    private static String receipt(JsonNode response) {
        String receipt = value(response, "msgid");
        return EastImProtocol.id(receipt) ? receipt : null;
    }
}
