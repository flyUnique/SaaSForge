package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies;
import io.saasforge.fileparsing.adapter.preprocess.PreprocessParameters;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugJson;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Frozen admitted ceilings; every operation consumes the same effective parameters and fixed deadline. */
final class ToolDebugLimits {
    private ToolDebugLimits() { }
    static JsonNode freeze(BuiltinToolDebugOperations.Dependencies ports,String code,JsonNode input,JsonNode parameters) {
        var properties=ports.properties();properties.validate();var pp=properties.getPreprocess();var json=ports.json();
        long bytes=Math.min(20971520,properties.getMaxInputBytes()),pixels=Math.min(40000000,properties.getMaxPixelsPerPage());int pages=Math.min(10000,properties.getMaxPages());
        ToolDebugJson.canonicalBytes(input,(int)Math.min(bytes,262144));ToolDebugJson.canonicalBytes(parameters,262144);
        long timeout=Math.min(300000,properties.getRequestTimeout().toMillis());
        if(code.equals("pdf.render"))timeout=Math.min(timeout,pp.getLocalPdfRenderTimeout().toMillis());
        if(code.equals("document.ai-extract"))timeout=Math.min(timeout,properties.getAi().getRequestTimeout().toMillis());
        var effective=ToolDebugLocalOperations.map(parameters);
        if(code.equals("pdf.render") && parameters.has("timeoutSeconds"))timeout=Math.min(timeout,Math.multiplyExact(parameters.path("timeoutSeconds").longValue(),1000));
        if(timeout<1)throw invalid("TOOL_DEBUG_TIMEOUT_INVALID");
        if(input.has("pageIndex") && (input.path("pageIndex").intValue()<0 || input.path("pageIndex").intValue()>=pages))throw invalid("TOOL_DEBUG_PAGE_LIMIT");
        if(input.path("candidates").isArray() && input.path("candidates").size()>pages)throw invalid("TOOL_DEBUG_PAGE_LIMIT");
        switch(code) {
            case "pdf.inspect","pdf.native-text" -> PreprocessParameters.tighten(effective,"maxPages",pages);
            case "pdf.render" -> tightenRender(effective,pages,pixels,bytes,pp.getLocalPdfRenderDpi(),timeout);
            case "image.normalize" -> {
                PreprocessParameters.tighten(effective,"maxWidth",pp.getMaxImageWidth());PreprocessParameters.tighten(effective,"maxHeight",pp.getMaxImageHeight());
                PreprocessParameters.tighten(effective,"maxPixels",Math.min(pixels,pp.getMaxImagePixels()));PreprocessParameters.tighten(effective,"maxSourcePixels",pp.getMaxImageSourcePixels());
                PreprocessParameters.tighten(effective,"maxOutputBytes",bytes);
            }
            case "region.crop" -> PreprocessParameters.tighten(effective,"maxOutputBytes",bytes);
            case "zip.member" -> {
                PreprocessParameters.tighten(effective,"maxMembers",pp.getMaxArchiveMembers());PreprocessParameters.tighten(effective,"maxMemberBytes",Math.min(bytes,pp.getMaxArchiveMemberBytes()));
                PreprocessParameters.tighten(effective,"maxTotalBytes",Math.min(bytes,pp.getMaxArchiveTotalBytes()));effective.put("maxDepth",0);
                effective.put("allowedContentTypes",FileParseArchivePolicies.allowedTypes(effective.get("allowedContentTypes"),pp.getAllowedArchiveMemberContentTypes()).stream().sorted().toList());
            }
            default -> { }
        }
        var render=new LinkedHashMap<String,Object>();tightenRender(render,pages,pixels,bytes,pp.getLocalPdfRenderDpi(),Math.min(timeout,pp.getLocalPdfRenderTimeout().toMillis()));
        var policy=json.valueToTree(Map.of("preprocess",io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings.configurationDigest(properties),
                "requestTimeout",properties.getRequestTimeout().toString(),"aiTimeout",properties.getAi().getRequestTimeout().toString(),"resourceGeneration",properties.getResourcePolicyGeneration()));
        var frozen=json.valueToTree(Map.of("maximumInputBytes",bytes,"maximumArtifactBytes",bytes,"maximumPages",pages,"maximumPixels",pixels,"maximumSourcePixels",Math.min(40000000,pp.getMaxImageSourcePixels()),"timeoutMillis",timeout,
                "effectiveParameters",effective,"pdfRenderParameters",render,"pdfTextParameters",Map.of("maxPages",pages),"policyDigest",ToolDebugJson.sha256Hex(policy,262144)));
        ((tools.jackson.databind.node.ObjectNode)frozen).put("pdfPreparationTimeoutMillis",Math.min(timeout,pp.getLocalPdfRenderTimeout().toMillis()));
        ToolDebugJson.canonicalBytes(input,(int)Math.min(bytes,262144));ToolDebugJson.canonicalBytes(frozen,262144);
        return JsonContractSupport.canonicalTree(frozen);
    }
    private static void tightenRender(Map<String,Object> parameters,int pages,long pixels,long bytes,int dpi,long timeoutMillis) {
        PreprocessParameters.tighten(parameters,"maxPages",pages);PreprocessParameters.tighten(parameters,"maxPixels",pixels);PreprocessParameters.tighten(parameters,"maxOutputBytes",bytes);
        PreprocessParameters.tighten(parameters,"dpi",dpi);PreprocessParameters.tighten(parameters,"timeoutSeconds",Math.max(1,timeoutMillis/1000));
    }
    static void verify(BuiltinToolDebugOperations.Dependencies ports,String code,JsonNode input,JsonNode parameters,JsonNode execution) {
        var accepted=execution.path("_frozenLimits");if(!accepted.isObject() || !ToolDebugJson.sha256Hex(accepted,262144).equals(ToolDebugJson.sha256Hex(freeze(ports,code,input,parameters),262144)))throw invalid("TOOL_DEBUG_LIMITS_CHANGED");
    }
    static JsonNode read(BuiltinToolDebugOperations.Dependencies ports,String code,JsonNode input,JsonNode parameters,JsonNode execution) {
        return execution.path("_frozenLimits").isObject()?execution.path("_frozenLimits"):freeze(ports,code,input,parameters);
    }
    private static IllegalArgumentException invalid(String code){return new IllegalArgumentException(code);}
}
