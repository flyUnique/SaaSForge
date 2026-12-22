package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileCandidateIdentityPostgresTest extends FileParseDebugSourcePostgresSupport {
    @Test void equalContentFromIndependentGroupsAndSameGroupCandidatesRemainIndependent() {
        jdbc.execute("truncate file_parse_candidate_item");
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("candidate",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(FileParseCandidateItemMapper.class);
        var session=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config));
        var repo=new MybatisFileParseCandidateItemRepository(session.getMapper(FileParseCandidateItemMapper.class),new FileParsingEntityConverter(JSON),new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(JSON));
        repo.save(candidate(10001,10,201,"document-first"));
        repo.save(candidate(10002,10,202,"document-second"));
        repo.save(candidate(10003,10,201,"document-third"));
        repo.save(candidate(10004,20,201,"document-first"));
        assertThat(repo.findByRequestId(7L,10L,100L)).hasSize(3).allSatisfy(item -> {
            assertThat(item.candidatePayload()).isEqualTo(JSON.readTree("{\"value\":1}"));
            assertThat(item.candidateDigest()).isEqualTo("48208f9428d64634bd8e28ff345bf0eab60d53c18fa2fbdb0b9bc1e84df2b5f6");
        });
        assertThat(repo.findByRequestId(7L,20L,100L)).hasSize(1);
        assertThatThrownBy(() -> repo.save(candidate(10005,10,201,"document-first"))).isInstanceOf(RuntimeException.class);
        var digest=candidate(10001,10,201,"document-first").candidateDigest();
        assertThat(repo.compareAndSetReviewState(7L,10L,100L,10001L,0,digest,FileParseCandidateItemState.ACCEPTED,"SYS_USER",9L,null,NOW,Map.of())).isTrue();
        assertThat(repo.findById(7L,10L,100L,10002L).orElseThrow().state()).isEqualTo(FileParseCandidateItemState.READY);
        assertThat(repo.compareAndSetReviewState(7L,20L,100L,10002L,0,digest,FileParseCandidateItemState.REJECTED,"SYS_USER",9L,null,NOW,Map.of())).isFalse();
    }
    @Test void partialNativeBuildRetryReusesOriginalIdentityAndAddsOnlyMissingSourceGroup() {
        jdbc.execute("truncate file_parse_candidate_item");
        var config=new com.baomidou.mybatisplus.core.MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new org.apache.ibatis.mapping.Environment("candidate",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),jdbc.getDataSource()));
        config.addMapper(FileParseCandidateItemMapper.class);
        var session=new org.mybatis.spring.SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(config));
        var repo=new MybatisFileParseCandidateItemRepository(session.getMapper(FileParseCandidateItemMapper.class),new FileParsingEntityConverter(JSON),new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(JSON));
        groups.save(new io.saasforge.fileparsing.core.workspace.FileParseGroup(301L,7L,10L,100L,"second","DOCUMENT",1,
                io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED,null,Map.of(),0,"SYS_USER",8L,null,NOW,"SYS_USER",8L,null,NOW));
        var sequence=new java.util.concurrent.atomic.AtomicLong(30000);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var failSecond=new java.util.concurrent.atomic.AtomicBoolean(true);
        var writer=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter(artifacts,relations,inputs,groups,repo,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseIssueRepository.class),org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCheckpointRepository.class),
                sequence::incrementAndGet,java.time.Clock.fixed(NOW,java.time.ZoneOffset.UTC)) {
            @Override public FileParseCandidateItem addCandidateItem(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite command) {
                if(calls.incrementAndGet()==2 && failSecond.get()) throw new IllegalStateException("second write unavailable");
                return tx.execute(status -> super.addCandidateItem(command));
            }
        };
        java.util.function.Supplier<io.saasforge.fileparsing.core.stage.FileParseProcessorContext> build=() -> new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(
                7L,10L,100L,io.saasforge.fileparsing.core.stage.FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidateGroups",java.util.List.of(Map.of("groupId","201","candidate",Map.of("value",1)),Map.of("groupId","301","candidate",Map.of("value",1)))),
                new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(requests.findSnapshotById(7L,10L,100L).orElseThrow(),
                        inputs.findByRequestId(7L,10L,100L),artifacts.findByRequestId(7L,10L,100L),groups.findByRequestId(7L,10L,100L),java.util.List.of(),
                        repo.findByRequestId(7L,10L,100L),java.util.List.of(),java.util.Optional.empty()),writer);
        var processor=new io.saasforge.fileparsing.adapter.capability.BuiltinBuildCandidateProcessor(JSON);
        assertThatThrownBy(() -> processor.execute(build.get())).hasMessage("second write unavailable");
        var original=repo.findByRequestId(7L,10L,100L).getFirst();
        failSecond.set(false);
        processor.execute(build.get());
        processor.execute(build.get());
        assertThat(repo.findByRequestId(7L,10L,100L)).hasSize(2).extracting(FileParseCandidateItem::groupId).containsExactly(201L,301L);
        assertThat(repo.findById(7L,10L,100L,original.candidateItemId()).orElseThrow()).isEqualTo(original);
    }

    private FileParseCandidateItem candidate(long id,long app,long group,String code) {
        var payload=JSON.readTree("{\"value\":1}");
        return new FileParseCandidateItem(id,7L,app,100L,31L,null,group,code,"v1",payload,CanonicalJson.sha256Hex(payload),100,0,0,
                FileParseCandidateItemState.READY,Map.of(),0,"SYSTEM",null,"test:build",NOW,"SYSTEM",null,"test:build",NOW,null);
    }
}
