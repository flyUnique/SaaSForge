package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** A PDF variant explicitly requires whole PDF pages from every possible upstream source. */
public final class FileParseInputRecipeProfiles {
    private FileParseInputRecipeProfiles() { }
    public static List<FileParsePreprocessRecipe> recipes(List<FileParseProfileDefinition.StageDefinition> stages, ObjectMapper mapper) {
        List<FileParsePreprocessRecipe> values = new ArrayList<>();
        for (var stage : stages) {
            if (stage.skipped()) continue;
            if (stage.processorCode().equals(ExtractionStrategyConfiguration.STRATEGY_PROCESSOR))
                ExtractionStrategyConfiguration.parse(stage.safeParameters(), mapper).stream().map(ExtractionStrategyConfiguration.Strategy::inputRecipe)
                        .filter(java.util.Objects::nonNull).forEach(values::add);
            if (stage.stageCode() == FileParseStageCode.BUSINESS_MATCH && stage.safeParameters().containsKey("repair"))
                PostQualityConfiguration.parse(stage.safeParameters(), mapper).stream().map(PostQualityConfiguration.Round::inputRecipe)
                        .filter(java.util.Objects::nonNull).forEach(values::add);
        }
        var distinct = new java.util.HashSet<String>();
        values.stream().map(FileParsePreprocessRecipe::digest).forEach(distinct::add);
        for (var stage : stages) if (!stage.skipped() && stage.safeParameters().containsKey("pdfRecovery"))
            FileParsePdfRecovery.parse(stage.safeParameters().get("pdfRecovery"), mapper).recipes().stream()
                    .map(FileParsePreprocessRecipe::digest).forEach(distinct::add);
        if (distinct.size() > 4)
            throw new IllegalArgumentException("Profile supports at most four distinct input variants");
        return List.copyOf(values);
    }
    public static void requireEffective(List<FileParseProfileDefinition.StageDefinition> root,
            List<FileParseProfileDefinition.StageDefinition> target, ObjectMapper mapper) {
        boolean targetRepair = target.stream().anyMatch(stage -> !stage.skipped() && stage.stageCode() == FileParseStageCode.BUSINESS_MATCH
                && stage.safeParameters().containsKey("repair"));
        List<FileParseProfileDefinition.StageDefinition> effective = new ArrayList<>();
        root.stream().filter(stage -> stage.stageCode() == FileParseStageCode.PREPROCESS
                || !targetRepair && stage.stageCode() == FileParseStageCode.BUSINESS_MATCH).forEach(effective::add);
        target.stream().filter(stage -> stage.stageCode() == FileParseStageCode.EXTRACT
                || targetRepair && stage.stageCode() == FileParseStageCode.BUSINESS_MATCH).forEach(effective::add);
        recipes(effective, mapper);
    }
    public static void requireSource(FileParseProfileDefinition source, List<FileParseProfileDefinition.StageDefinition> target, ObjectMapper mapper) {
        requireSource(source.inputPolicy(), source.stages(), target, mapper);
    }

    public static void requireSource(FileParseProfileDefinition.InputPolicy policy,
            List<FileParseProfileDefinition.StageDefinition> source, List<FileParseProfileDefinition.StageDefinition> target,
            ObjectMapper mapper) {
        requireEffective(source, target, mapper);
        if (recipes(target, mapper).stream().noneMatch(FileParseInputRecipe::pdf)) return;
        var preprocess = source.stream().filter(s -> !s.skipped() && s.stageCode() == FileParseStageCode.PREPROCESS).toList();
        if (!policy.allowedContentTypes().equals(Set.of("application/pdf")) || preprocess.size() != 1
                || !preprocess.getFirst().processorCode().equals("builtin.document-preprocess")
                || preprocess.getFirst().safeParameters().containsKey("regions"))
            throw new IllegalArgumentException("PDF_PAGE input recipes require a PDF-only whole-page preprocessing source");
    }
}
