package org.libprunus.ai.request

import java.nio.file.Path
import javax.tools.DiagnosticCollector
import javax.tools.StandardLocation
import javax.tools.ToolProvider
import spock.lang.Specification
import spock.lang.TempDir

class JsonApiDependencyIntegrationSpec extends Specification {

    @TempDir
    Path output

    def "a consumer can compile against JSON-bearing AI request signatures"() {
        given:
        def source = output.resolve('JsonBinding.java').toFile()
        source.setText('''
            package consumer;

            import org.libprunus.ai.request.AnswerFormat;
            import org.libprunus.ai.request.FunctionTool;
            import org.libprunus.ai.request.NamedValue;
            import org.libprunus.json.JsonString;
            import org.libprunus.json.JsonValue;

            public final class JsonBinding {
                public JsonValue value() {
                    return new NamedValue("kite", new JsonString("inventory")).value();
                }

                public JsonValue schema(FunctionTool tool) {
                    return new AnswerFormat.JsonText(tool.inputSchema()).schema();
                }
            }
            '''.stripIndent(), 'UTF-8')
        def compiler = ToolProvider.getSystemJavaCompiler()
        def diagnostics = new DiagnosticCollector<>()

        when:
        def compiled = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null).withCloseable { files ->
            files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, [output])
            compiler.getTask(null, files, diagnostics, ['-proc:none'], null,
                    files.getJavaFileObjects(source)).call()
        }

        then:
        assert compiled : diagnostics.diagnostics.join(System.lineSeparator())
        output.resolve('consumer/JsonBinding.class').toFile().isFile()
    }
}
