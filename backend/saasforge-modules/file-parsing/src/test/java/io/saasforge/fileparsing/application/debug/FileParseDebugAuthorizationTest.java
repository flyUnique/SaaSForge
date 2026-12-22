package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseDebugRequesterResolver;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class FileParseDebugAuthorizationTest {
    @Test void currentDebugRequesterNotOriginalRequesterControlsSourceAndTargetAccessWithoutFakeSession() {
        var scope = new Scope(7L,10L);
        var contexts = mock(FileParseDebugRequesterResolver.class);
        var current = new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        when(contexts.resolve(scope,9L)).thenReturn(current);
        var requests = mock(FileParseRequestRepository.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(10L);
        when(request.requestId()).thenReturn(100L); when(request.businessHandlerCode()).thenReturn("source");
        when(request.bizType()).thenReturn("GENERIC"); when(request.bizId()).thenReturn("document");
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        var source = mock(FileParseBusinessHandler.class); when(source.handlerCode()).thenReturn("source");
        var target = mock(FileParseBusinessHandler.class); when(target.handlerCode()).thenReturn("target");
        var access = new FileParseDebugAuthorization(contexts, requests,new FileParseBusinessHandlerRegistry(List.of(source,target)));
        var resolved = access.forExecution(scope,9L,"async-job:200",100L,List.of("target"));
        assertThat(resolved.actor().actorId()).isEqualTo(9L);
        assertThat(resolved.sessionId()).isNull();
        doThrow(new SecurityException("target withdrawn")).when(target).requireAccess(any(),any(),eq(FileParseBusinessAction.READ_SENSITIVE));
        assertThatThrownBy(() -> access.forExecution(scope,9L,"async-job:200",100L,List.of("target"))).hasMessage("target withdrawn");
        assertThatThrownBy(() -> access.forExecution(new Scope(8L,10L),9L,"async-job:200",100L,List.of("target")))
                .isInstanceOf(RuntimeException.class);
    }
    @Test void typedTargetsAreRevalidatedForExecutionAndTerminalHttpReads() {
        var scope = new Scope(7L,10L);
        var current = new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        var requests = mock(FileParseRequestRepository.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(10L);
        when(request.requestId()).thenReturn(100L); when(request.businessHandlerCode()).thenReturn("target");
        when(request.bizType()).thenReturn("GENERIC"); when(request.bizId()).thenReturn("document");
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn("target");
        var targets = mock(FileParseDebugTargetService.class);
        var frozen = FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE);
        var access = new FileParseDebugAuthorization((s,u) -> current, requests,
                () -> new FileParseBusinessHandlerRegistry(List.of(handler)), () -> targets);
        access.forExecutionTargets(scope,9L,"async-job:200",100L,List.of(frozen));
        access.forHttpTargets(current.withSessionId(90L),100L,List.of(frozen));
        assertThatThrownBy(() -> access.forHttpTargets(current.withSessionId(90L),100L,List.of(frozen,frozen,frozen)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("exact candidate/baseline handlers required");
        access.forHttpSourceProfiles(current.withSessionId(90L),100L,List.of(frozen,frozen,frozen));
        doThrow(new IllegalArgumentException("TARGET_WITHDRAWN")).when(targets).revalidate(any(),eq(frozen));
        assertThatThrownBy(() -> access.forExecutionTargets(scope,9L,"async-job:200",100L,List.of(frozen))).hasMessage("TARGET_WITHDRAWN");
        assertThatThrownBy(() -> access.forHttpTargets(current.withSessionId(90L),100L,List.of(frozen))).hasMessage("TARGET_WITHDRAWN");
        assertThatThrownBy(() -> access.forHttpTargets(current,100L,List.of(frozen))).isInstanceOf(SecurityException.class);
    }
}
