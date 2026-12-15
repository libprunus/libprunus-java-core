package org.libprunus.ai.protocol

import static org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock.Kind.*
import static org.libprunus.ai.request.fixture.RequestTestData.generationBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.mediaBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.cache.CacheBlockBytes
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock
import org.libprunus.ai.request.FunctionTool
import org.libprunus.ai.request.NamedValue
import org.libprunus.ai.request.RunInstructions
import org.libprunus.json.JsonString
import spock.lang.Specification

class RequestBlocksSpec extends Specification {
    private static final NamedValue BINDING = new NamedValue('record', new JsonString('sample'))
    private static final int ENOUGH_BYTES = 2048
    private enum Boundary { NO_BYTES, INSTRUCTION, NO_BINDING_SPACE, BINDING_INVALID, BINDING_MISMATCH,
        MEDIA, RUN_INSTRUCTIONS, COMPLETE }

    def 'projection stops at the first invalid block or exhausted budget and retains only the admitted prefix'() {
        given:
        def requested = generationBuilder(versionContext: [BINDING], media: [mediaBuilder().build()],
            runInstructions: new RunInstructions(utf8('Read the record.')), shared: [BINDING],
            turn: [BINDING]).build()
        def projection = new BindingBoundary(bindingResult)
        int instruction = utf8('"' + requested.instruction().text() + '"').size()
        int maximum = switch (boundary) {
            case Boundary.NO_BYTES -> 0
            case Boundary.INSTRUCTION -> instruction - 1
            case Boundary.NO_BINDING_SPACE -> instruction
            case Boundary.MEDIA -> instruction + bindingResult.bytes().size()
            case Boundary.RUN_INSTRUCTIONS -> instruction + bindingResult.bytes().size() + requested.media().first().content().size()
            case Boundary.BINDING_INVALID, Boundary.BINDING_MISMATCH, Boundary.COMPLETE -> ENOUGH_BYTES
        }
        def blocks = new RequestBlocks(projection, maximum)

        when:
        def problem = blocks.project(requested)

        then:
        verifyAll {
            problem == Optional.ofNullable(expected)
            blocks.freeze().collect { it instanceof ProjectedBlock.Media ? ProjectedBlock.Media : it.kind() } == kinds
            projection.encoded == [BINDING] * calls
        }

        where:
        boundary                  | bindingResult                        || expected                                       | kinds                         | calls
        Boundary.NO_BYTES        | written()                           || ProtocolPlan.ProjectionProblem.TOO_LARGE      | []                            | 0
        Boundary.INSTRUCTION     | written()                           || ProtocolPlan.ProjectionProblem.TOO_LARGE      | []                            | 0
        Boundary.NO_BINDING_SPACE| written()                           || ProtocolPlan.ProjectionProblem.TOO_LARGE      | [INSTRUCTION]                 | 0
        Boundary.BINDING_INVALID | BlockEncoding.Problem.INVALID       || ProtocolPlan.ProjectionProblem.INVALID        | [INSTRUCTION]                 | 1
        Boundary.BINDING_MISMATCH| BlockEncoding.Problem.BINDING_MISMATCH || ProtocolPlan.ProjectionProblem.BINDING_MISMATCH | [INSTRUCTION]              | 1
        Boundary.MEDIA           | written()                           || ProtocolPlan.ProjectionProblem.TOO_LARGE      | [INSTRUCTION, VERSION_CONTEXT]| 1
        Boundary.RUN_INSTRUCTIONS | written()                         || ProtocolPlan.ProjectionProblem.TOO_LARGE      | [INSTRUCTION, VERSION_CONTEXT, ProjectedBlock.Media] | 1
        Boundary.COMPLETE        | written()                           || null | [INSTRUCTION, VERSION_CONTEXT, ProjectedBlock.Media, RUN_INSTRUCTIONS, SHARED, TURN] | 3
    }

    private static BlockEncoding.Written written() { new BlockEncoding.Written(utf8('{"value":"sample"}')) }

    private static final class BindingBoundary implements CompiledBlockProjection {
        final List<NamedValue> encoded = []
        private final BlockEncoding result

        BindingBoundary(BlockEncoding result) { this.result = result }

        BlockEncoding projectBinding(NamedValue value, int maximumBytes) {
            encoded.add(value)
            result
        }

        CacheBlockBytes.ToolBlock projectTool(String name, FunctionTool definition) {
            throw new AssertionError('No tools were offered')
        }
    }
}
