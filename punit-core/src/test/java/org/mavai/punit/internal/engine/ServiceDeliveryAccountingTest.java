package org.mavai.punit.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mavai.punit.api.criterion.Criteria.meeting;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.NoFactors;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.spec.DeliveryCause;
import org.mavai.punit.api.spec.ExceptionPolicy;
import org.mavai.punit.api.spec.Experiment;
import org.mavai.punit.api.spec.SampleExecutor;
import org.mavai.punit.api.spec.SampleObserver;
import org.mavai.punit.api.spec.ServiceDelivery;

class ServiceDeliveryAccountingTest {
    private static final class Service implements ServiceContract<NoFactors, Integer, Integer> {
        @Override public Criteria<Integer> criteria() {
            return Criteria.of(
                    meeting().<Integer>zeroFailures().name("first").satisfies("exists", Outcome::ok),
                    meeting().<Integer>zeroFailures().name("second").satisfies("positive",
                            i -> i > 0 ? Outcome.ok(i) : DeliveryCause.UNREACHABLE.fail("check only")));
        }

        @Override public Outcome<Integer> invoke(Integer input, TokenTracker tracker) {
            if (input < 6) return DeliveryCause.values()[input].fail("exhausted");
            return switch (input) {
                case 6 -> Outcome.fail("other", "server-error", "mavai-delivery");
                case 7 -> Outcome.fail(DeliveryCause.NAMESPACE, "unknown", "client-deadline");
                case 8 -> throw new IllegalStateException("unreachable");
                case 9 -> Outcome.ok(0);
                default -> retry(input);
            };
        }

        private Outcome<Integer> retry(int input) {
            Outcome<Integer> result = DeliveryCause.CLIENT_DEADLINE.fail("first attempt");
            if (result instanceof Outcome.Fail<?>) {
                result = input == 10 ? Outcome.ok(input) : DeliveryCause.PEER_TIMEOUT.fail("last attempt");
            }
            return result;
        }
    }

    private static final class ReverseExecutor implements SampleExecutor {
        @Override public <F, I, O> void runSamples(ServiceContract<F, I, O> contract,
                List<I> inputs, int count, int start, SampleObserver<O> observer, BooleanSupplier stop) {
            IntStream.range(0, count).parallel().forEach(i -> {
                int index = count - 1 - i;
                try {
                    observer.onSample(index, contract.apply(inputs.get((start + index) % inputs.size()),
                            TokenTracker.create()), Duration.ZERO);
                } catch (IllegalStateException defect) {
                    observer.onDefect(index, defect, Duration.ZERO);
                }
            });
        }
    }

    @Test
    void onlyFinalRecognisedServiceFailuresCountRegardlessOfCompletionOrder() {
        for (var engine : List.of(new Engine(), new Engine(new ReverseExecutor()))) {
            var sampling = Sampling.<NoFactors, Integer, Integer>builder()
                    .serviceContractFactory(f -> new Service())
                    .inputs(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)
                    .samples(120).onException(ExceptionPolicy.FAIL_SAMPLE).build();
            var spec = Experiment.measuring(sampling, NoFactors.INSTANCE).build();
            engine.run(spec);
            var counts = spec.lastSummary().orElseThrow().criterionSampleCounts();
            assertThat(counts).hasSize(2).allSatisfy(row -> {
                assertThat(row.total()).isEqualTo(120);
                assertThat(row.applyFail()).isEqualTo(100);
                assertThat(row.conditionFail()).isEqualTo(row.criterionId().equals("first") ? 0 : 10);
                ServiceDelivery delivery = row.serviceDelivery().orElseThrow();
                assertThat(delivery.total()).isEqualTo(70);
                for (var cause : DeliveryCause.values()) {
                    assertThat(delivery.undeliveredByCause()).containsEntry(cause,
                            cause == DeliveryCause.PEER_TIMEOUT ? 20 : 10);
                }
            });
        }
    }

    @Test
    void coverageIsAnImmutableSnapshot() {
        var values = new EnumMap<DeliveryCause, Integer>(DeliveryCause.class);
        values.put(DeliveryCause.SERVER_ERROR, 2);
        var snapshot = new ServiceDelivery(values);
        values.clear();
        assertThat(snapshot.total()).isEqualTo(2);
        assertThatThrownBy(() -> snapshot.undeliveredByCause().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new ServiceDelivery(Map.of(DeliveryCause.CLIENT_DEADLINE, 0)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
