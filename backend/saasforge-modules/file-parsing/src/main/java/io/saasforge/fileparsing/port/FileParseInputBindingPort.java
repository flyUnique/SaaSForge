package io.saasforge.fileparsing.port;

public interface FileParseInputBindingPort {

    FileParseSourceInputDescriptor describeSourceInput(DescribeFileParseSourceInputCommand command);

    FileParseSourceInputContent readSourceInputContent(ReadFileParseSourceInputContentCommand command);

    FileParseSourceInputDescriptor createSourceInput(CreateFileParseSourceInputCommand command);

    void attachProcessingInput(AttachFileParseInputBindingCommand command);
}
