package ca.yorku.plannedagent.app;

import com.google.gson.JsonObject;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;

import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/** Owns and checks the exporter for one evaluation input. */
final class EvalTrace implements AutoCloseable {

    private final CheckedExporter exporter;
    private final SdkTracerProvider provider;

    EvalTrace(SpanExporter delegate) {
        exporter = new CheckedExporter(delegate);
        provider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
    }

    static EvalTrace fromSettings(JsonObject settings) {
        String endpoint = settings.get("OTEL_EXPORTER_OTLP_TRACES_ENDPOINT").getAsString();
        String protocol = settings.get("OTEL_EXPORTER_OTLP_TRACES_PROTOCOL").getAsString();
        String headers = settings.get("OTEL_EXPORTER_OTLP_TRACES_HEADERS").getAsString();
        String prefix = "Authorization=";
        if (!protocol.equals("http/protobuf") || !headers.startsWith(prefix + "Bearer ")) {
            throw new IllegalArgumentException("Expected the OTLP settings from the course runner");
        }
        return new EvalTrace(OtlpHttpSpanExporter.builder().setEndpoint(endpoint)
                .addHeader("Authorization", headers.substring(prefix.length()))
                .setTimeout(Duration.ofSeconds(3)).build());
    }

    Tracer tracer() {
        return provider.get("ca.yorku.plannedagent.eval");
    }

    void requireDelivered() {
        boolean flushed = provider.forceFlush().join(4, TimeUnit.SECONDS).isSuccess();
        boolean delivered = !exporter.exports.isEmpty()
                && CompletableResultCode.ofAll(exporter.exports).join(4, TimeUnit.SECONDS).isSuccess();
        if (!flushed || !delivered) {
            throw new IllegalStateException("Trace export failed");
        }
    }

    @Override
    public void close() {
        provider.close();
    }

    private static final class CheckedExporter implements SpanExporter {
        private final SpanExporter delegate;
        private final Collection<CompletableResultCode> exports = new ConcurrentLinkedQueue<>();

        CheckedExporter(SpanExporter delegate) {
            this.delegate = delegate;
        }

        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            CompletableResultCode result = delegate.export(spans);
            exports.add(result);
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return delegate.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return delegate.shutdown();
        }
    }
}
