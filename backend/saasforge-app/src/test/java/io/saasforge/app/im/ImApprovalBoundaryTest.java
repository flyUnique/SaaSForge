package io.saasforge.app.im;

import io.saasforge.app.im.agent.ImApprovalBridge;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ImApprovalBoundaryTest {
    @Test void rejectsSplitTransactionsAndRequiresExplicitImAndAgentApprovalPermissionsBeforeDiscovery() {
        var tx=new TransactionTemplate(mock(PlatformTransactionManager.class));
        assertThatThrownBy(()->bridge(tx,new TransactionTemplate(mock(PlatformTransactionManager.class))))
                .isInstanceOf(ImException.class).hasMessage("IM_APPROVAL_TRANSACTION_REQUIRED");
        var bridge=bridge(tx,tx);
        assertThatThrownBy(()->bridge.discover(ImIdentityAdapterTest.context(11L,22L,33L,44L),55L,10))
                .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
    }
    private ImApprovalBridge bridge(TransactionTemplate im,TransactionTemplate agent) {
        return new ImApprovalBridge(new ImApplicationPolicy(new ImScope(11L,22L)::equals),null,null,null,null,null,null,null,null,
                null,null,null,null,im,agent,()->99L,Clock.systemUTC());
    }
}
