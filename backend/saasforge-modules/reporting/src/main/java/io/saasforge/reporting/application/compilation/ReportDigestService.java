package io.saasforge.reporting.application.compilation;

import io.saasforge.common.crypto.Sha256Digests;
import java.nio.charset.StandardCharsets;

public final class ReportDigestService {
    public String definitionDigest(String canonicalJson) { return digest("report-definition-v1", canonicalJson); }
    public String compiledPlanDigest(String canonicalJson) { return digest("report-plan-v1", canonicalJson); }
    public String rendererDigest(String canonicalJson) { return digest("report-renderer-v1", canonicalJson); }
    public String installedDigest(String canonicalJson) { return digest("report-installed-v1", canonicalJson); }
    private static String digest(String prefix, String value) { return Sha256Digests.bytes((prefix + "\n" + value).getBytes(StandardCharsets.UTF_8)); }
}
