package org.libprunus.ai.protocol.fixture

import java.nio.charset.StandardCharsets
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.protocol.BlockEncoding
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedRequest
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.SummarySelection
import org.libprunus.core.bytes.Bytes
import org.libprunus.core.bytes.BytesBuilder
import org.libprunus.json.JsonOutput
import org.libprunus.json.JsonString
import org.libprunus.json.JsonWriter

final class BatchMemberWriter {
    private final int cap
    private final BytesBuilder body
    private BlockEncoding.Problem problem

    private BatchMemberWriter(int cap) {
        this.cap = cap
        body = BytesBuilder.withCapacityHint(0, cap)
    }

    static BlockEncoding encode(CustomId id, ProjectedRequest request, int cap) {
        if (cap <= 0) return BlockEncoding.Problem.TOO_LARGE
        new BatchMemberWriter(cap).write(id, request)
    }

    private BlockEncoding write(CustomId id, ProjectedRequest request) {
        literal('{"custom_id":')
        quoted(id.text())
        boolean context = false
        for (def block : request.blocks()) {
            if (problem != null) return problem
            if (block instanceof ProjectedBlock.Text && block.kind() == ProjectedBlock.Kind.INSTRUCTION) {
                literal(',"input":')
                raw(block.bytes())
                continue
            }
            literal(context ? ',' : ',"context":[')
            context = true
            if (block instanceof ProjectedBlock.Media) {
                literal('{"kind":"MEDIA","mime":')
                quoted(block.value().type().mime())
                literal(',"hex":"')
                def content = block.value().content()
                if (content.size() > (cap - body.size()) / 2) return BlockEncoding.Problem.TOO_LARGE
                literal(HexFormat.of().formatHex(content.toArray()))
                literal('"}')
            } else {
                literal('{"kind":"' + block.kind().name() + '","value":')
                if (block.kind() == ProjectedBlock.Kind.RUN_INSTRUCTIONS) {
                    quoted(BatchTestProtocol.text(block.bytes()))
                } else {
                    raw(block.bytes())
                }
                literal('}')
            }
        }
        if (context) literal(']')
        if (!(request.format() instanceof AnswerFormat.Text)) literal(',"format":"' + request.format().class.simpleName + '"')
        def reasoning = request.reasoning()
        reasoning.effort().ifPresent { effort -> literal(',"effort":'); quoted(effort.spelling()) }
        if (reasoning.summary() != SummarySelection.OMIT) literal(',"summary":"' + reasoning.summary().name() + '"')
        if (request.maximumOutputTokens() != 1) literal(',"maximum_output_tokens":' + request.maximumOutputTokens())
        literal('}')
        problem ?: new BlockEncoding.Written(body.seal())
    }

    private void raw(Bytes source) {
        if (problem != null) return
        if (source.size() > cap - body.size()) {
            problem = BlockEncoding.Problem.TOO_LARGE
            return
        }
        body.append(source.asReadOnlyBuffer())
    }

    private void literal(String ascii) {
        if (problem != null) return
        if (ascii.length() > cap - body.size()) {
            problem = BlockEncoding.Problem.TOO_LARGE
            return
        }
        def bytes = ascii.getBytes(StandardCharsets.US_ASCII)
        body.append(bytes, 0, bytes.length)
    }

    private void quoted(String text) {
        if (problem != null) return
        int remaining = cap - body.size()
        if (remaining == 0) {
            problem = BlockEncoding.Problem.TOO_LARGE
            return
        }
        def encoded = BlockEncoding.from(JsonWriter.canonical(new JsonString(text), remaining, JsonOutput.bytes(remaining)))
        if (encoded instanceof BlockEncoding.Written) raw(encoded.bytes())
        else problem = encoded
    }
}
