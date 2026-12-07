package de.campusshop.dispatch.service;

import de.campusshop.dispatch.controller.DiscountController;
import de.campusshop.dispatch.controller.ProblemReportAdvice;
import de.campusshop.dispatch.exception.ActiveDiscountException;
import de.campusshop.dispatch.model.Discount;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.state.Action;
import net.jqwik.api.state.ActionChain;
import net.jqwik.api.state.Transformer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Runs random action sequences against the real services and a small model of one tariff's discount.
 */
class DiscountModelTest {

    private static final BigDecimal BASE_FEE = new BigDecimal("4.50");

    private enum State { NONE, ACTIVE, EXPIRED }

    private static class Model {
        private State state = State.NONE;
        private BigDecimal discountAmount;
        private Instant validUntil;

        private void apply(BigDecimal amount, Instant until) {
            state = State.ACTIVE;
            discountAmount = amount;
            validUntil = until;
        }

        private void timeIs(Instant now) {
            if (state == State.ACTIVE && now.compareTo(validUntil) >= 0) {
                state = State.EXPIRED;
            }
        }

        private BigDecimal charge() {
            return state == State.ACTIVE ? BASE_FEE.subtract(discountAmount) : BASE_FEE;
        }
    }

    private static class Run {
        private final DiscountFixture system = new DiscountFixture(BASE_FEE);
        private final Model model = new Model();
        // only used for DELETE, which never reaches the reader
        private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DiscountController(null, system.discountService))
                .setControllerAdvice(new ProblemReportAdvice(system.clock))
                .build();

        private void moveClockTo(Instant time) {
            system.now = time;
            model.timeIs(time);
        }

        private void matchesModel() {
            Optional<Discount> discount = system.discounts.get(DiscountFixture.TARIFF_CODE);
            assertThat(discount.isPresent()).isEqualTo(model.state != State.NONE);
            assertThat(discount.filter(d -> d.isActiveAt(system.now)).isPresent()).isEqualTo(model.state == State.ACTIVE);
        }
    }

    private static class ApplyDiscount implements Action.Independent<Run> {
        @Override
        public Arbitrary<Transformer<Run>> transformer() {
            Arbitrary<BigDecimal> amounts = Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("4.49")).ofScale(2);
            Arbitrary<Long> durations = Arbitraries.longs().between(Duration.ofDays(1).toSeconds(), Duration.ofDays(7).toSeconds());
            return Combinators.combine(amounts, durations).as((amount, seconds) -> Transformer.mutate(
                    "apply " + amount + " for " + Duration.ofSeconds(seconds),
                    run -> {
                        Instant now = run.system.now;
                        Instant validUntil = now.plusSeconds(seconds);
                        if (run.model.state == State.ACTIVE) {
                            assertThatThrownBy(() -> run.system.apply(amount, now, validUntil))
                                    .isInstanceOf(ActiveDiscountException.class);
                        } else {
                            run.system.apply(amount, now, validUntil);
                            run.model.apply(amount, validUntil);
                        }
                    }));
        }
    }

    private static class AdvanceClock implements Action.Independent<Run> {
        @Override
        public Arbitrary<Transformer<Run>> transformer() {
            return Arbitraries.longs().between(1, Duration.ofDays(8).toSeconds()).map(seconds -> Transformer.mutate(
                    "advance " + Duration.ofSeconds(seconds),
                    run -> run.moveClockTo(run.system.now.plusSeconds(seconds))));
        }
    }

    /** Does nothing without an active discount; a jqwik precondition would block shrinking. */
    private record JumpBeforeEnd(Duration beforeEnd) implements Action.Independent<Run> {
        @Override
        public Arbitrary<Transformer<Run>> transformer() {
            return Arbitraries.just(Transformer.mutate(
                    "jump to " + beforeEnd + " before validUntil",
                    run -> {
                        if (run.model.state == State.ACTIVE) {
                            run.moveClockTo(run.model.validUntil.minus(beforeEnd));
                        }
                    }));
        }
    }

    private static class EndEarly implements Action.Independent<Run> {
        @Override
        public Arbitrary<Transformer<Run>> transformer() {
            return Arbitraries.just(Transformer.mutate("end early", run -> {
                Optional<Discount> before = run.system.discounts.get(DiscountFixture.TARIFF_CODE);
                deleteIsRefused(run.mvc);
                assertThat(run.system.discounts.get(DiscountFixture.TARIFF_CODE)).isEqualTo(before);
            }));
        }

        private void deleteIsRefused(MockMvc mvc) {
            try {
                mvc.perform(delete("/discounts")).andExpect(status().isMethodNotAllowed());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static class RegisterShipment implements Action.Independent<Run> {
        @Override
        public Arbitrary<Transformer<Run>> transformer() {
            return Arbitraries.bigDecimals().between(new BigDecimal("0.1"), new BigDecimal("30.0")).ofScale(1)
                    .map(weight -> Transformer.mutate("register " + weight + " kg", run -> {
                        BigDecimal expected = run.model.charge().add(new BigDecimal("1.20").multiply(weight))
                                .multiply(new BigDecimal("1.10")).setScale(2, RoundingMode.HALF_UP);
                        assertThat(run.system.register(weight).totalCharge()).isEqualTo(expected);
                    }));
        }
    }

    @Provide
    Arbitrary<ActionChain<Run>> actions() {
        return ActionChain.startWith(Run::new)
                .withAction(new ApplyDiscount())
                .withAction(new AdvanceClock())
                .withAction(new JumpBeforeEnd(Duration.ZERO))
                .withAction(new JumpBeforeEnd(Duration.ofSeconds(1)))
                .withAction(new EndEarly())
                .withAction(new RegisterShipment());
    }

    @Property
    void everyActionMatchesTheModel(@ForAll("actions") ActionChain<Run> actions) {
        actions.withInvariant("matches the model", Run::matchesModel).run();
    }
}
