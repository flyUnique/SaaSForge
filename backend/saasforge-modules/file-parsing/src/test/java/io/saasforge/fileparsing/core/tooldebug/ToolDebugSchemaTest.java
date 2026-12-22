package io.saasforge.fileparsing.core.tooldebug;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.common.json.JsonContractSupport;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolDebugSchemaTest {
    @Test void longAcyclicReferenceChainsAreRejectedWithoutExhaustingASmallStack() throws Exception {
        for(String order:new String[]{"forward","reverse"}) {
            var process=new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Xss256k","-Xmx48m","-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),ChainProbe.class.getName(),order).redirectErrorStream(true).start();
            boolean finished=process.waitFor(15,java.util.concurrent.TimeUnit.SECONDS);if(!finished)process.destroyForcibly();
            assertThat(finished).isTrue();assertThat(process.exitValue()).as(order+": "+new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).isZero();
        }
    }
    public static final class ChainProbe {
        public static void main(String[] arguments) {
            var json=JsonContractSupport.strictMapper();var schema=json.createObjectNode().put("$ref","#/$defs/d0");var definitions=schema.putObject("$defs");
            for(int position=0;position<4000;position++){int i=arguments.length>0&&arguments[0].equals("reverse")?3999-position:position;var item=definitions.putObject("d"+i);if(i==3999)item.put("type","string");else item.put("$ref","#/$defs/d"+(i+1));}
            ToolDebugJson.canonicalBytes(schema,262144);
            try {ToolDebugSchema.requireLocal(schema);System.exit(2);}catch(IllegalArgumentException expected){System.exit(0);}catch(StackOverflowError unbounded){System.exit(3);}
        }
    }
    @Test void externalReferencesAndCustomDialectOrBaseCannotTriggerHttpSchemaReads() throws Exception {
        var requests=new AtomicInteger();var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/schema",exchange->{requests.incrementAndGet();byte[] body="{\"type\":\"object\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();});server.start();
        try {
            String uri="http://127.0.0.1:"+server.getAddress().getPort()+"/schema";
            for(String key:new String[]{"$ref","$dynamicRef","$recursiveRef","$id","$schema"}) {
                var schema=JsonContractSupport.strictMapper().createObjectNode().put(key,uri);
                assertThatThrownBy(()->{ToolDebugSchema.requireLocal(schema);com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance()).getSchema(schema).validate(JsonContractSupport.strictMapper().createObjectNode());})
                        .hasMessage("TOOL_DEBUG_SCHEMA_REFERENCE_INVALID");
            }
            var hidden=JsonContractSupport.strictMapper().createObjectNode().put("type","array");hidden.putObject("unevaluatedItems").put("$ref",uri);
            assertThatThrownBy(()->{ToolDebugSchema.requireLocal(hidden);com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance()).getSchema(hidden).validate(JsonContractSupport.strictMapper().createArrayNode().add(1));})
                    .hasMessage("TOOL_DEBUG_SCHEMA_REFERENCE_INVALID");
            assertThat(requests).hasValue(0);
        } finally {server.stop(0);}
    }
    @Test void localDefinitionsWorkAndReferenceNamedOrdinaryDataIsRetained() {
        var json=JsonContractSupport.strictMapper();var schema=json.readTree("{\"type\":\"object\",\"$defs\":{\"text\":{\"type\":\"string\"}},\"properties\":{\"$ref\":{\"$ref\":\"#/$defs/text\"}},\"default\":{\"$ref\":\"https://ordinary.example/value\"}}");
        ToolDebugSchema.requireLocal(schema);assertThat(schema.path("default").path("$ref").asString()).isEqualTo("https://ordinary.example/value");
        assertThat(com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance()).getSchema(schema).validate(json.readTree("{\"$ref\":\"ordinary data\"}"))).isEmpty();
        assertThatThrownBy(()->ToolDebugSchema.requireLocal(json.readTree("{\"$ref\":\"#\"}"))).hasMessage("TOOL_DEBUG_SCHEMA_REFERENCE_INVALID");
        assertThatThrownBy(()->ToolDebugSchema.requireLocal(json.readTree("{\"type\":\"array\",\"unevaluatedItems\":{\"$ref\":\"#\"}}"))).hasMessage("TOOL_DEBUG_SCHEMA_REFERENCE_INVALID");
    }
}
