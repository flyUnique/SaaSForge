package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;

/** Registered computation outside owner locks; every successful input is published before a provider call. */
public final class FileParseDebugInputPreparer {
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugTechnicalFiles files;
    private final FileParsePreprocessRegistry recipes;
    public FileParseDebugInputPreparer(FileParseDebugExecutionOwner owners,FileParseDebugTechnicalFiles files,FileParsePreprocessRegistry recipes) {
        this.owners=owners; this.files=files; this.recipes=recipes;
    }
    public FileParseDebugTechnicalFile image(FileParseDebugExecution execution,FileParseDebugTechnicalPlan.CallSelection choice,
            FileParseDebugTechnicalPlan.Call call,FileParseArtifact source,byte[] bytes,int limit,long maximumPixels,Integer pageIndex,boolean owned) {
        if(call.inputRecipe()==null && !owned) return null;
        String inputDigest=pageIndex==null || call.pageIndex()!=null?source.checksumSha256():Sha256Digests.framed(source.checksumSha256(),pageIndex.toString());
        for(var role:java.util.List.of(Role.INPUT_PNG,Role.INPUT_JPEG)) {
            var old=files.find(execution,choice,source,inputDigest,role);
            if(old!=null) {
                if(old.parentTechnicalFileId()!=null) throw new IllegalStateException("DEBUG_TECHNICAL_MEMBERSHIP_INVALID");
                if(!java.util.Objects.equals(old.pageIndex(),pageIndex)) throw new IllegalStateException("DEBUG_TECHNICAL_PAGE_CHANGED");
                FileParseDebugSourceBytes.verifyDerivedImage(files.read(execution,choice,source,old,limit),old.role().contentType(),old.geometry(),maximumPixels);
                return old;
            }
        }
        FileParseAffineGeometry geometry=null; String type=source.contentType();
        if(call.inputRecipe()!=null && !(source.contentType().startsWith("image/") && call.inputRecipe().code().equals("debug-pdf-render"))) for(var step:call.inputRecipe().steps()) {
            owners.requireProvider(execution,choice.side());
            var result=recipes.require(step.operation()).execute(new FileParsePreprocessOperation.Input(bytes,type,pageIndex==null?source.pageIndex():pageIndex),step.parameters());
            bytes=result.bytes(); type=result.contentType();
            if(bytes.length>limit) throw new IllegalArgumentException("DEBUG_COMPARE_INPUT_BUDGET");
            if(type.equals("application/pdf")) {
                if(result.geometry()!=null) throw new IllegalArgumentException("DEBUG_COMPARE_RECIPE_GEOMETRY");
                continue;
            }
            if(result.geometry()==null) throw new IllegalArgumentException("DEBUG_COMPARE_RECIPE_OUTPUT_UNSUPPORTED");
            FileParseDebugSourceBytes.verifyDerivedImage(bytes,type,result.geometry(),maximumPixels);
            geometry=geometry==null?result.geometry():geometry.compose(result.geometry());
        }
        if(geometry==null && source.contentType().startsWith("image/")) {
            try {
                var image=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
                geometry=FileParseAffineGeometry.scale(image.getWidth(),image.getHeight(),image.getWidth(),image.getHeight());
            } catch(java.io.IOException failure) { throw new IllegalArgumentException("DEBUG_COMPARE_IMAGE_INVALID",failure); }
        }
        if(geometry==null) throw new IllegalArgumentException("DEBUG_COMPARE_RECIPE_IMAGE_REQUIRED");
        FileParseDebugSourceBytes.verifyDerivedImage(bytes,type,geometry,maximumPixels);
        return files.save(execution,choice,source,inputDigest,type.equals("image/png")?Role.INPUT_PNG:Role.INPUT_JPEG,null,geometry,bytes,limit,pageIndex,null);
    }
    public FileParseDebugTechnicalFile imagePrepared(FileParseDebugExecution execution,FileParseDebugTechnicalPlan.CallSelection choice,
            FileParseDebugTechnicalPlan.Call call,FileParseArtifact source,FileParseDebugPreparedFlowInput selected,int limit,long maximumPixels,Integer pageIndex) {
        selected.require(execution,choice,source);var parent=selected.file();
        if(call.inputRecipe()==null || parent.role().image() && call.inputRecipe().code().equals("debug-pdf-render"))return parent;
        Integer actualPage=parent.pageIndex()!=null?parent.pageIndex():pageIndex;
        if(parent.role()==Role.INPUT_PDF && actualPage==null)actualPage=0;
        for(var role:java.util.List.of(Role.INPUT_PNG,Role.INPUT_JPEG)) {
            var old=files.find(execution,choice,source,parent.digest(),role);
            if(old!=null) {
                if(!java.util.Objects.equals(old.parentTechnicalFileId(),parent.id()) || !java.util.Objects.equals(old.pageIndex(),actualPage))
                    throw new IllegalStateException("DEBUG_TECHNICAL_MEMBERSHIP_INVALID");
                FileParseDebugSourceBytes.verifyDerivedImage(files.read(execution,choice,source,old,limit),old.media().contentType(),old.geometry(),maximumPixels);
                return old;
            }
        }
        byte[] bytes=files.readPrepared(execution,choice,source,selected,limit);String type=parent.media().contentType();
        FileParseAffineGeometry geometry=parent.geometry();
        var frame=parent.role().image()?parent.media().childFrame(parent.fileId()):null;
        for(var step:call.inputRecipe().steps()) {
            owners.requireProvider(execution,choice.side());selected.require(execution,choice,source);
            var result=recipes.require(step.operation()).execute(new FileParsePreprocessOperation.Input(bytes,type,actualPage),step.parameters());
            bytes=result.bytes();type=result.contentType();
            if(bytes.length>limit)throw new IllegalArgumentException("DEBUG_COMPARE_INPUT_BUDGET");
            if(type.equals("application/pdf")) {
                if(result.geometry()!=null)throw new IllegalArgumentException("DEBUG_COMPARE_RECIPE_GEOMETRY");
                continue;
            }
            if(result.geometry()==null)throw new IllegalArgumentException("DEBUG_COMPARE_RECIPE_OUTPUT_UNSUPPORTED");
            FileParseDebugSourceBytes.verifyDerivedImage(bytes,type,result.geometry(),maximumPixels);
            geometry=geometry==null?result.geometry():geometry.compose(result.geometry());
            if(frame==null)frame=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(
                    io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.PDF_PAGE,null,actualPage);
        }
        if(geometry==null || frame==null)throw new IllegalArgumentException("DEBUG_COMPARE_RECIPE_IMAGE_REQUIRED");
        FileParseDebugSourceBytes.verifyDerivedImage(bytes,type,geometry,maximumPixels);
        var media=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia(type,geometry.outputWidth(),geometry.outputHeight(),frame);
        return files.savePreparedInput(execution,choice,source,selected,Role.input(type),geometry,bytes,limit,actualPage,media);
    }
    public FileParseDebugTechnicalFile textPrepared(FileParseDebugExecution execution,FileParseDebugTechnicalPlan.CallSelection choice,
            FileParseDebugTechnicalPlan.Call call,FileParseArtifact source,FileParseDebugPreparedFlowInput selected,int limit) {
        selected.require(execution,choice,source);var parent=selected.file();
        if(parent.role()!=Role.INPUT_PDF)throw new IllegalArgumentException("DEBUG_COMPARE_NATIVE_PDF_RECIPE_REQUIRED");
        var recipe=call.inputRecipe();
        if(recipe==null)recipe=new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("debug-pdf-text","1",java.util.List.of(
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                        io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation.descriptor(),java.util.Map.of())));
        if(!recipe.code().equals("debug-pdf-text") || recipe.steps().size()!=1 || !recipe.steps().getFirst().operation().code().equals("pdfbox.native-text"))
            throw new IllegalArgumentException("DEBUG_COMPARE_NATIVE_PDF_RECIPE_REQUIRED");
        var old=files.find(execution,choice,source,parent.digest(),Role.INPUT_TEXT);
        if(old!=null) {
            if(!java.util.Objects.equals(old.parentTechnicalFileId(),parent.id()))throw new IllegalStateException("DEBUG_TECHNICAL_MEMBERSHIP_INVALID");
            files.read(execution,choice,source,old,limit);return old;
        }
        byte[] bytes=files.readPrepared(execution,choice,source,selected,limit);var step=recipe.steps().getFirst();
        owners.requireProvider(execution,choice.side());
        var result=recipes.require(step.operation()).execute(new FileParsePreprocessOperation.Input(bytes,parent.media().contentType(),parent.pageIndex()),step.parameters());
        if(!result.contentType().equals("text/plain") || result.geometry()!=null || result.bytes().length>limit)throw new IllegalArgumentException("DEBUG_COMPARE_INPUT_BUDGET");
        bytes=io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.text(result.bytes()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return files.savePreparedInput(execution,choice,source,selected,Role.INPUT_TEXT,null,bytes,limit,parent.pageIndex(),
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("text/plain",null,null,null));
    }
    public FileParseDebugTechnicalFile text(FileParseDebugExecution execution,FileParseDebugTechnicalPlan.CallSelection choice,
            FileParseDebugTechnicalPlan.Call call,FileParseArtifact source,byte[] bytes,int limit) {
        var old=files.find(execution,choice,source,source.checksumSha256(),Role.INPUT_TEXT);
        if(old!=null) { if(old.parentTechnicalFileId()!=null) throw new IllegalStateException("DEBUG_TECHNICAL_MEMBERSHIP_INVALID"); files.read(execution,choice,source,old,limit); return old; }
        if(source.contentType().equals("application/pdf")) {
            if(call.inputRecipe()==null || call.inputRecipe().steps().size()!=1 || !call.inputRecipe().steps().getFirst().operation().code().equals("pdfbox.native-text"))
                throw new IllegalArgumentException("DEBUG_COMPARE_NATIVE_PDF_RECIPE_REQUIRED");
            var step=call.inputRecipe().steps().getFirst();
            bytes=recipes.require(step.operation()).execute(new FileParsePreprocessOperation.Input(bytes,source.contentType(),null),step.parameters()).bytes();
        }
        bytes=io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.text(bytes).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return files.save(execution,choice,source,source.checksumSha256(),Role.INPUT_TEXT,null,null,bytes,limit,null,null);
    }
}
