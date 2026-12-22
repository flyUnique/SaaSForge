package io.saasforge.app.im;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImApiService;
import io.saasforge.app.im.web.ImMemberView;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImParticipant;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImMemberViewTest {
    @Test void refusesAnEnrichedPageAfterMembershipPageOrGlobalPermissionWithdrawal() {
        var context=ImIdentityAdapterTest.context(11L,22L,33L,44L);
        var member=new ImParticipant(9007199254740993L,11L,22L,55L,33L,false,true,0L,33L,null,null,Instant.EPOCH,null,null);
        for (String failure : List.of("page", "membership", "permission")) {
            var policy=mock(ImApplicationPolicy.class);
            var conversations=mock(ImConversationService.class);
            var queries=mock(ImUiQueries.class);
            var api=new ImApiService(policy,null,null,conversations,null,null,queries,null,null,null,null,null,null,null);
            when(conversations.participants(any(),anyLong(),anyLong(),anyInt())).thenReturn(List.of(member));
            when(queries.memberViews(any(),any())).thenAnswer(call -> {
                if (failure.equals("page")) {
                    when(conversations.participants(any(),anyLong(),anyLong(),anyInt())).thenReturn(List.of());
                } else if (failure.equals("membership")) {
                    when(conversations.participants(any(),anyLong(),anyLong(),anyInt())).thenThrow(new ImException("IM_MEMBERSHIP_REQUIRED"));
                } else {
                    doThrow(new ImException("IM_PERMISSION_DENIED")).when(policy).require(context,"im:conversation:read");
                }
                return List.of(ImMemberView.of(member,"Protected name"));
            });
            assertThatThrownBy(() -> api.members(context,55L,0,20)).isInstanceOf(ImException.class)
                    .hasMessage(failure.equals("page")?"IM_CONCURRENT_CHANGE":failure.equals("membership")?"IM_MEMBERSHIP_REQUIRED":"IM_PERMISSION_DENIED");
        }
    }
    @Test void inactiveMembershipKeepsItsMetadataButNeverClaimsACurrentIdentityName() {
        var member=new ImParticipant(9007199254740993L,11L,22L,55L,33L,false,false,99L,33L,44L,null,Instant.EPOCH,Instant.EPOCH,null);
        var view=ImMemberView.of(member,"Former identity");
        assertThat(view.displayName()).isNull();
        assertThat(view.principalId()).isEqualTo(33L);
        assertThat(view.readSequence()).isEqualTo(99L);
    }
}
