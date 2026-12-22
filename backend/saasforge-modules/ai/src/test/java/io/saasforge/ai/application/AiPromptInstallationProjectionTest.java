package io.saasforge.ai.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

class AiPromptInstallationProjectionTest {
    private final AiPromptInstallationService service=new AiPromptInstallationService(mock(AiUseCaseRepository.class),mock(AiPromptTemplateRepository.class),
            mock(AiPromptInstallationRepository.class),mock(AiModelProfileRegistry.class),mock(MetadataOwnerAuthorizationPort.class),mock(NativeInstallationJournal.class),Clock.systemUTC());
    @Test void existingAuthorConfigurationIsAValidUnpublishedProjection() {
        var root=new AiUseCase(1L,2L,null,"author",AiExecutionMode.SYNC,false,null,"model",7,false,1L,1L,Instant.EPOCH,Instant.EPOCH,0L);
        var history=new AiPromptInstallationRepository.History(new NativeMetadataOwner(MetadataScope.APP,2L,null),"author",1,7,null,"a".repeat(64));
        var state=new AiPromptInstallationService.State(root,history,null,false,"b".repeat(64));
        assertThatCode(()->service.projection(state)).doesNotThrowAnyException();
        assertThat(service.projection(state)).isNotEqualTo(service.projection(new AiPromptInstallationService.State(null,history,null,false,null)));
    }
}
