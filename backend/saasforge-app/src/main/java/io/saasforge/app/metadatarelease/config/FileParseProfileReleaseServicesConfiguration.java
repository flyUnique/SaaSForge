package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.fileparsing.autoconfigure.FileParsingInstallationPersistenceAutoConfiguration;
import io.saasforge.fileparsing.autoconfigure.FileParsingRuntimeAutoConfiguration;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingInstallationPersistenceAutoConfiguration.class, FileParsingRuntimeAutoConfiguration.class,
        IamPersistenceAutoConfiguration.class, NativeInstallationJournalAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({FileParseProfileRepository.class, FileParseProfileInstallationRepository.class, FileParseProfileDefinitionValidator.class,
        MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class, ObjectMapper.class, Clock.class})
public class FileParseProfileReleaseServicesConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseProfileInstallationService fileParseProfileInstallationService(FileParseProfileRepository repository,
            FileParseProfileInstallationRepository publications, FileParseProfileDefinitionValidator validator, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, ObjectMapper mapper, Clock clock) {
        return new FileParseProfileInstallationService(repository, publications, validator, authority, journal, mapper, clock);
    }
}
