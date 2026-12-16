package ca.yorku.plannedagent.app;

import ca.yorku.plannedagent.ai.LlmRequest;
import ca.yorku.plannedagent.agent.Tool;
import ca.yorku.plannedagent.agent.ToolResult;
import ca.yorku.plannedagent.model.Workspace;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EvalTraceTest {

    @Test
    void decoratorsExportRealModelAndToolCallsUnderAgentSpan() {
        RecordingExporter exporter = new RecordingExporter(true);
        try (EvalTrace trace = new EvalTrace(exporter);
             EvalInstrumentation calls = new EvalInstrumentation("fake-model", Duration.ofSeconds(1))) {
            calls.begin(trace);
            var root = trace.tracer().spanBuilder("invoke_agent PlannedAgent").startSpan();
            try (var ignored = root.makeCurrent()) {
                var llm = calls.decorate(request -> "actual model reply");
                assertEquals("actual model reply", llm.complete(new LlmRequest("system prompt",
                        List.of("user: hello", "agent: previous reply"), false)));
                Tool tool = calls.decorate(new Tool() {
                    public String name() {
                        return "test_tool";
                    }

                    public String description() {
                        return "test";
                    }

                    public ToolResult run(Map<String, String> args, Workspace workspace) {
                        return ToolResult.ok("actual tool result");
                    }
                });
                assertEquals("actual tool result", tool.run(Map.of("key", "value"), new Workspace()).text);
            } finally {
                root.end();
            }
            trace.requireDelivered();
            assertEquals(3, exporter.spans.size());
            SpanData model = exporter.spans.get(0);
            assertEquals("chat fake-model", model.getName());
            assertEquals(root.getSpanContext().getSpanId(), model.getParentSpanId());
            assertEquals("chat", attribute(model, "gen_ai.operation.name"));
            assertEquals("fake-model", attribute(model, "gen_ai.request.model"));
            assertTrue(attribute(model, "gen_ai.input.messages").contains("system prompt"));
            assertTrue(attribute(model, "gen_ai.input.messages").contains("assistant"));
            assertTrue(attribute(model, "gen_ai.output.messages").contains("actual model reply"));
            SpanData tool = exporter.spans.get(1);
            assertEquals("execute_tool test_tool", tool.getName());
            assertEquals(root.getSpanContext().getSpanId(), tool.getParentSpanId());
            assertEquals("test_tool", attribute(tool, "gen_ai.tool.name"));
            assertTrue(attribute(tool, "gen_ai.tool.call.arguments").contains("value"));
            assertEquals("actual tool result", attribute(tool, "gen_ai.tool.call.result"));
        }
    }

    @Test
    void failedExportIsNeverReportedDelivered() {
        try (EvalTrace trace = new EvalTrace(new RecordingExporter(false))) {
            trace.tracer().spanBuilder("failed export").startSpan().end();
            assertThrows(IllegalStateException.class, trace::requireDelivered);
        }
    }

    @Test
    void noExportsIsNotDelivery() {
        try (EvalTrace trace = new EvalTrace(new RecordingExporter(true))) {
            assertThrows(IllegalStateException.class, trace::requireDelivered);
        }
    }

    private String attribute(SpanData span, String key) {
        return span.getAttributes().get(AttributeKey.stringKey(key));
    }

    private static final class RecordingExporter implements SpanExporter {
        private final List<SpanData> spans = new ArrayList<>();
        private final boolean success;

        RecordingExporter(boolean success) {
            this.success = success;
        }

        public CompletableResultCode export(Collection<SpanData> batch) {
            spans.addAll(batch);
            return success ? CompletableResultCode.ofSuccess() : CompletableResultCode.ofFailure();
        }

        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }
}
