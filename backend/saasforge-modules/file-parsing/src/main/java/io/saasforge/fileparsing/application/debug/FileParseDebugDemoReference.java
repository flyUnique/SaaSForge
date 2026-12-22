package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Deterministic, non-sensitive reference input and independent human-authored Golden values. No runtime writes. */
public final class FileParseDebugDemoReference {
    public static final String FILENAME = "file-parsing-flow-reference-v" + FileParseDebugDemoProfileDefinitionFactory.VERSION_NO + ".zip";
    private static final JsonMapper JSON = new JsonMapper();
    private static final List<Member> MEMBERS = List.of(
            new Member("01-primary.txt", "Flow reference document. This first page has enough readable native content for the primary quality rule. Its complete original text and order must be preserved."),
            new Member("02-short.txt", "Short native note.")
    );
    private static final byte[] SAMPLE = archive();
    private static final JsonNode EXPECTED = expected();
    private static final FileParseGoldenAssertions ASSERTIONS = new FileParseGoldenAssertions(
            List.of("/pages/0/sourceReferences/0/artifactId", "/pages/0/sourceReferences/0/debugTechnicalFileId",
                    "/pages/1/sourceReferences/0/artifactId", "/pages/1/sourceReferences/0/debugTechnicalFileId"),
            Map.of(), Map.of(), List.of("/pages/0/text", "/pages/1/text", "/pages/0/sourceReferences/0/checksumSha256",
                    "/pages/1/sourceReferences/0/checksumSha256"), List.of(), List.of(), null, 100, 2, 1);

    public byte[] sampleBytes() { return SAMPLE.clone(); }

    public FileParseDebugDemoReferenceView view() {
        return new FileParseDebugDemoReferenceView(FileParseDebugDemoProfileDefinitionFactory.PROFILE_CODE,
                FileParseDebugDemoProfileDefinitionFactory.VERSION_NO, FILENAME, "application/zip", SAMPLE.length,
                Sha256Digests.bytes(SAMPLE), "原生 Flow：两页并行、条件判断、充分文字与可读短文本质量备用。",
                List.of("在新建解析中初始化当前参考配置，上传本 ZIP；确认两个成员属于同一分组，等待实际解析完成。",
                        "新建 Golden 样本并追加版本，选择该真实请求的完整 ROOT、两页及所需回放证据，再显式应用本期望并保存。",
                        "只忽略动态技术 ID；正文、页序、来源摘要、两页及一个候选必须保持一致。",
                        "图片和无原生文字的扫描件需要另行配置真实 OCR/AI 执行档；本例不自动调用外部服务。",
                        "示例 Handler 只演示技术流转，不能替代独立业务模块的真实匹配、校验及采纳入库。"), EXPECTED, ASSERTIONS);
    }

    private record Member(String name, String text) {
        byte[] bytes() { return text.getBytes(StandardCharsets.UTF_8); }
    }

    private static byte[] archive() {
        try (var output = new ByteArrayOutputStream(); var zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (var member : MEMBERS) {
                byte[] bytes = member.bytes();
                var crc = new CRC32(); crc.update(bytes);
                var entry = new ZipEntry(member.name());
                entry.setTime(0L); entry.setMethod(ZipEntry.STORED); entry.setSize(bytes.length); entry.setCompressedSize(bytes.length); entry.setCrc(crc.getValue());
                zip.putNextEntry(entry); zip.write(bytes); zip.closeEntry();
            }
            zip.finish(); return output.toByteArray();
        } catch (IOException failure) {
            throw new IllegalStateException("built-in reference archive cannot be created", failure);
        }
    }

    private static JsonNode expected() {
        var root = JSON.createObjectNode(); var pages = root.putArray("pages");
        for (var member : MEMBERS) {
            var page = pages.addObject(); page.put("text", member.text()); page.putObject("fields"); page.putArray("tables");
            page.putArray("sourceReferences").addObject().put("checksumSha256", Sha256Digests.bytes(member.bytes()));
        }
        root.putArray("textBlocks"); root.putArray("tables"); root.putArray("warnings");
        return root;
    }
}
