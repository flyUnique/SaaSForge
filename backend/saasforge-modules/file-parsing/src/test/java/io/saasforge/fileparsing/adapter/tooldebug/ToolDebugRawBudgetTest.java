package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.security.PrincipalType;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ToolDebugRawBudgetTest {
    @Test void manyIndividuallyAdmissibleExponentsAreRejectedBeforeNativeRetentionInsideFortyEightMebibytes() throws Exception {
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Xmx48m","-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),Probe.class.getName()).redirectErrorStream(true).start();
        boolean finished=process.waitFor(20,TimeUnit.SECONDS);if(!finished)process.destroyForcibly();
        assertThat(finished).isTrue();assertThat(process.exitValue()).as(new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8)).isZero();
    }
    @Test void aValidRawIsOwnedBeforeTheCallerCanProjectIt() {
        var ledger=new Ledger();var fixture=new Fixture(ledger,false);var fact=ledger.prepare(fixture.call,fixture.request).fact();
        var result=ToolDebugBoundedNativeServices.ai(fixture.ports).dispatch(fact,identity->{throw new AssertionError("no media");},()->{});
        assertThat(result.state()).isEqualTo(AiNativeModelRepository.State.RETURNED);assertThat(ledger.returned).isEqualTo(1);
        assertThat(result.result().output().path("amount").intValue()).isEqualTo(1);
    }
    public static final class Probe {
        public static void main(String[] arguments) {
            try {
                var ledger=new Ledger();var fixture=new Fixture(ledger,true);var fact=ledger.prepare(fixture.call,fixture.request).fact();
                var result=ToolDebugBoundedNativeServices.ai(fixture.ports).dispatch(fact,identity->{throw new AssertionError("no media");},()->{});
                if(result.state()!=AiNativeModelRepository.State.KNOWN_FAILED || !"AI_NATIVE_RESULT_BUDGET_REJECTED".equals(result.failureCode()) || ledger.returned!=0)System.exit(2);
            } catch(OutOfMemoryError unsafeExpansion){System.exit(3);}
        }
    }
    private static final class Fixture {
        final BuiltinToolDebugOperations.Dependencies ports;final AiModelRequest request;final AiNativeModelCall call;
        Fixture(Ledger ledger,boolean oversized) {
            var json=JsonContractSupport.strictMapper();var profile=new AiModelProfile("model","controlled","model",1000,100);
            AiModelProvider provider=new AiModelProvider() {
                @Override public String providerCode(){return "controlled";}
                @Override public Set<AiProviderCapability> capabilities(){return Set.of(AiProviderCapability.STRUCTURED_OUTPUT);}
                @Override public AiModelResponse generate(AiModelRequest request) {
                    var output=json.createObjectNode();if(oversized){var values=output.putArray("values");for(int index=0;index<40;index++)values.add(new BigDecimal("1e1000000"));}else output.put("amount",1);
                    return new AiModelResponse("actual-provider-return",output,1,1);
                }
            };
            AiNativeModelTargetResolver models=(app,code,version)->new AiNativeModelTargetResolver.Binding(new AiResolvedModelProfile(profile,provider,provider.capabilities()),"a".repeat(64));
            request=new AiModelRequest("model","model",List.of(AiMessage.userText("extract")),0,100,Duration.ofSeconds(1),json.createObjectNode().put("type","object"),List.of(),AiToolChoiceMode.NONE,new AiModelInvocationContext(10L,7L,"trace"));
            call=new AiNativeModelCall(7L,10L,"tool-debug:actual:raw", "b".repeat(64),AiNativeModelCall.requestDigest(request),Instant.parse("2026-11-06T00:01:00Z"),new AiNativeModelCall.Origin(501L,1,"async-job:501",new AsyncJobRequester(PrincipalType.SYS_USER,88L)),new AiNativeModelCall.Target("1",profile,"a".repeat(64)),List.of());
            ports=new BuiltinToolDebugOperations.Dependencies(null,null,null,null,null,null,null,null,null,null,null,null,ledger,null,null,null,null,null,null,json,new BuiltinToolDebugOperations.ExecutionPolicy(new FileParsingProperties(),models,null));
        }
    }
    private static final class Ledger implements AiNativeModelRepository {
        Fact fact;int returned;
        @Override public Preparation prepare(AiNativeModelCall call,AiModelRequest request){fact=new Fact(901L,call,request,"producer",State.RESERVED,null,null,null,null,null);return new Preparation(fact,true);}
        @Override public Optional<Fact> find(Long tenant,Long app,Long id){return Optional.of(fact);}
        @Override public boolean claim(Fact original){if(fact.state()!=State.RESERVED)return false;set(State.DISPATCHED,null,null);return true;}
        @Override public void returned(Fact original,AiModelResponse result){returned++;JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(result));set(State.RETURNED,result,null);}
        @Override public void knownFailure(Fact original,String code,boolean retryable){set(State.KNOWN_FAILED,null,code);}
        @Override public void unknown(Fact original,String code){set(State.UNKNOWN,null,code);}
        private void set(State state,AiModelResponse result,String failure){fact=new Fact(fact.id(),fact.call(),fact.request(),fact.producerToken(),state,result,result==null?null:"c".repeat(64),failure,false,null);}
    }
}
