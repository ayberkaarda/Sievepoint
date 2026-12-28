package dev.sievepoint.engine;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.util.List;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;

class TelemetryTest {

    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String PARENT = "00-" + TRACE + "-00f067aa0ba902b7-01";

    private final InMemorySpanExporter spans = InMemorySpanExporter.create();

    /** New traces never begin, so what is traced was traced by the sender. */
    private Telemetry telemetry() {
        SdkTracerProvider provider = SdkTracerProvider.builder()
                .setSampler(Sampler.parentBased(Sampler.alwaysOff()))
                .addSpanProcessor(SimpleSpanProcessor.create(spans))
                .build();
        Tracer tracer = provider.get("test");
        return new Telemetry(
                new SimpleMeterRegistry(),
                new OtelPropagator(ContextPropagators.create(W3CTraceContextPropagator.getInstance()), tracer));
    }

    @Test
    void goesOnWithTheTraceOfTheSender() {
        RecordHeaders headers = new RecordHeaders();
        headers.add("traceparent", PARENT.getBytes(UTF_8));

        telemetry()
                .trace(
                        "decide",
                        headers,
                        () -> assertThat(new String(
                                        headers.lastHeader("traceparent").value(), UTF_8))
                                .startsWith("00-" + TRACE)
                                .endsWith("-01")
                                .isNotEqualTo(PARENT));

        assertThat(headers.headers("traceparent")).hasSize(1);
        assertThat(spans.getFinishedSpanItems()).singleElement().satisfies(span -> {
            assertThat(span.getName()).isEqualTo("decide");
            assertThat(span.getParentSpanId()).isEqualTo("00f067aa0ba902b7");
        });
    }

    @Test
    void recordsThatNobodyTracesStayAsTheyAre() {
        RecordHeaders headers = new RecordHeaders();
        telemetry().trace("decide", headers, () -> {});
        assertThat(headers).isEmpty();
    }

    @Test
    void nonsenseFromTheSenderDoesNotStopAPayment() {
        RecordHeaders headers = new RecordHeaders();
        headers.add("traceparent", new byte[] {-1, 0, 7});
        headers.add("tracestate", null);
        boolean[] done = new boolean[1];
        telemetry().trace("decide", headers, () -> done[0] = true);
        assertThat(done[0]).isTrue();
    }

    @Test
    void whatWatchesCannotStopAPayment() {
        Telemetry broken = new Telemetry(new SimpleMeterRegistry(), new Propagator() {
            @Override
            public List<String> fields() {
                return List.of();
            }

            @Override
            public <C> void inject(TraceContext context, C carrier, Setter<C> setter) {
                throw new IllegalStateException("broken");
            }

            @Override
            public <C> Span.Builder extract(C carrier, Getter<C> getter) {
                throw new IllegalStateException("broken");
            }
        });
        int[] done = new int[1];
        broken.trace("decide", new RecordHeaders(), () -> done[0]++);
        assertThat(done[0]).isEqualTo(1);
    }

    @Test
    void aLaterStepNeverBeginsATrace() {
        SdkTracerProvider always = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(spans))
                .build();
        Telemetry telemetry = new Telemetry(
                new SimpleMeterRegistry(),
                new OtelPropagator(
                        ContextPropagators.create(W3CTraceContextPropagator.getInstance()), always.get("test")));
        telemetry.follow("watch device", new RecordHeaders(), () -> {});
        assertThat(spans.getFinishedSpanItems()).isEmpty();
        RecordHeaders headers = new RecordHeaders();
        headers.add("traceparent", PARENT.getBytes(UTF_8));
        telemetry.follow("watch device", headers, () -> {});
        assertThat(spans.getFinishedSpanItems()).hasSize(1);
    }

    @Test
    void aProblemIsNotSwallowed() {
        assertThatThrownBy(() -> telemetry().trace("decide", new RecordHeaders(), () -> {
                    throw new IllegalStateException("no rules");
                }))
                .hasMessage("no rules");
    }
}
