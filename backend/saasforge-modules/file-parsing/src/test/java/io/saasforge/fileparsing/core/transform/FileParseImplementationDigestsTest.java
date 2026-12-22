package io.saasforge.fileparsing.core.transform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.tools.ToolProvider;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseImplementationDigestsTest {
    @TempDir Path directory;
    @Test void anAnonymousExecutionBodyChangeCannotHideBehindIdenticalOuterClassBytes() throws Exception {
        var first=compile("first","one");var second=compile("second","two");
        assertThat(Files.readAllBytes(first.resolve("ClosureProbe.class"))).isEqualTo(Files.readAllBytes(second.resolve("ClosureProbe.class")));
        try(var firstLoader=new URLClassLoader(new java.net.URL[]{first.toUri().toURL()},null);
                var secondLoader=new URLClassLoader(new java.net.URL[]{second.toUri().toURL()},null)) {
            var firstType=firstLoader.loadClass("ClosureProbe");var secondType=secondLoader.loadClass("ClosureProbe");
            assertThat(firstType.getDeclaredClasses()).isEmpty();
            assertThat(FileParseImplementationDigests.of(firstType)).isNotEqualTo(FileParseImplementationDigests.of(secondType));
        }
    }
    private Path compile(String name,String result) throws Exception {
        var target=Files.createDirectory(directory.resolve(name));var source=target.resolve("ClosureProbe.java");
        Files.writeString(source,"public class ClosureProbe { public java.util.function.Supplier<String> body() { return new java.util.function.Supplier<String>() { public String get() { return \""+result+"\"; } }; } }");
        assertThat(ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","21","-d",target.toString(),source.toString())).isZero();return target;
    }
}
