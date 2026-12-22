package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowPublicationPostgresTest extends FileParseFlowPostgresSupport {
    @Test void anActualChildCanPublishWhileItsReceiptWaitsWithoutInventingAProcessorContext() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update file_parse_stage_receipt set status='WAITING_NODES',pending_flow_nodes=true,flow_run_id=? where id=400",run.id());
        var authority=new MybatisFileParseFlowArtifactAuthority(store);var calls=new AtomicInteger();
        var result=authority.transact(lease,context -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(context.scope()).isEqualTo(new FileParseExecutionScope(7L,10L,100L));
            assertThat(context.receiptId()).isEqualTo(400L);assertThat(context.ownerGeneration()).isEqualTo(7);
            assertThat(context.executionRef()).isEqualTo(lease.executionRef());calls.incrementAndGet();return "published";
        });
        assertThat(result).isEqualTo("published");assertThat(calls).hasValue(1);
    }
    @Test void cancelledOrForgedWorkersNeverEnterThePublicationCallback() {
        var node=ready(freeze());var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();var calls=new AtomicInteger();
        var authority=new MybatisFileParseFlowArtifactAuthority(store);
        var forged=new FileParseFlowNodeLease(node,lease.attemptId(),lease.attemptNo(),lease.authority(),"forged",lease.executionRef());
        assertThatThrownBy(() -> authority.transact(forged,context -> calls.incrementAndGet())).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        assertThatThrownBy(() -> authority.transact(lease,context -> calls.incrementAndGet())).isInstanceOf(IllegalStateException.class);
        assertThat(calls).hasValue(0);
    }
}
