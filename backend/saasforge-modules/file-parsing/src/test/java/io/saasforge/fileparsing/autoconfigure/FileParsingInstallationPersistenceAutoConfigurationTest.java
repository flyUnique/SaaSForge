package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileVersionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingInstallationPersistenceAutoConfigurationTest {
    private final FileParseProfileMapper profiles = mock(FileParseProfileMapper.class);
    private final FileParseProfileVersionMapper versions = mock(FileParseProfileVersionMapper.class);
    private final FileParsingEntityConverter converter = mock(FileParsingEntityConverter.class);
    private final FileParseProfileRepository repository = mock(FileParseProfileRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParsingInstallationPersistenceAutoConfiguration.class))
            .withBean(FileParseProfileMapper.class, () -> profiles).withBean(FileParseProfileVersionMapper.class, () -> versions)
            .withBean(FileParsingEntityConverter.class, () -> converter);

    @Test void nativePersistenceAssemblesWithoutIo() {
        runner.withBean(FileParseProfileRepository.class, () -> repository).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseProfileInstallationRepository.class);
            verifyNoInteractions(profiles, versions, converter, repository);
        });
    }
    @Test void missingNativeRepositoryDoesNotCreateAnInstallationAdapter() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(FileParseProfileInstallationRepository.class));
    }
}
