package io.saasforge.app.im;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImBindingChannelViewTest {
    @Test void refusesSafeNamesWhenCurrentBindingAuthorityIsWithdrawnDuringLookup() {
        var policy=mock(ImApplicationPolicy.class);
        var jdbc=mock(JdbcTemplate.class);
        var context=ImIdentityAdapterTest.context(11L,22L,33L,44L);
        var queries=new ImUiQueries(jdbc,policy,null,null,null,null,null,null,null);
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<ImUiQueries.NativeChannel>>any(),
                any(Object[].class))).thenAnswer(call -> {
                    doThrow(new ImException("IM_PERMISSION_DENIED")).when(policy).require(context,"im:binding:manage");
                    return List.of(new ImUiQueries.NativeChannel(9007199254740993L,"Scoped name",55L,"main"));
                });
        assertThatThrownBy(() -> queries.bindingChannels(context,0,20)).isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
    }
}
