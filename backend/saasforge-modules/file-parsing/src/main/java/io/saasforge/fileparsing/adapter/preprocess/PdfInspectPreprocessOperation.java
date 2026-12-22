package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;
import java.util.Objects;

/** One immutable inspection document; its page manifest can be expanded by Flow without rendering a page. */
public final class PdfInspectPreprocessOperation implements FileParsePreprocessOperation {
    private final FileParsePdfInspector inspector;
    public PdfInspectPreprocessOperation(FileParsePdfInspector inspector) {this.inspector=Objects.requireNonNull(inspector);}
    public static FileParsePreprocessIdentity descriptor() {
        return new FileParsePreprocessIdentity("pdfbox.inspect","1-pdfbox-"+org.apache.pdfbox.util.Version.getVersion(),
                FileParseImplementationDigests.of(PdfInspectPreprocessOperation.class,FileParsePdfInspector.class,PreprocessParameters.class,org.apache.pdfbox.Loader.class));
    }
    @Override public FileParsePreprocessIdentity identity() {return descriptor();}
    @Override public Output execute(Input input,Map<String,Object> parameters) {
        PreprocessParameters.keys(parameters,"maxPages");
        if(!"application/pdf".equals(input.contentType()) || input.bytes().length>67108864)throw new IllegalArgumentException("PDF inspection source exceeds its contract");
        var result=inspector.inspect(input.bytes(),new FileParsePdfInspector.Policy((int)PreprocessParameters.number(parameters,"maxPages",200,10000)));
        var metadata=Map.<String,Object>of("pageCount",result.pageCount());
        return new Output(JsonMapper.builder().build().writeValueAsBytes(metadata),"application/json",null,metadata);
    }
}
