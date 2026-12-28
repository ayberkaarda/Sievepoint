package dev.sievepoint.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.DoubleRange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlaceTest {

    private static final long HALF_THE_EARTH = 20_015_115;

    @Test
    void knowsTheWayFromBerlinToLisbon() {
        assertThat(Payments.BERLIN.metresTo(Payments.LISBON)).isBetween(2_310_000L, 2_316_000L);
    }

    @Property
    void aWayIsAsLongAsTheWayBack(
            @ForAll @DoubleRange(min = -90, max = 90) double latitude,
            @ForAll @DoubleRange(min = -180, max = 180) double longitude,
            @ForAll @DoubleRange(min = -90, max = 90) double otherLatitude,
            @ForAll @DoubleRange(min = -180, max = 180) double otherLongitude) {
        Place here = new Place("Here", "DE", latitude, longitude);
        Place there = new Place("There", "DE", otherLatitude, otherLongitude);

        assertThat(here.metresTo(there)).isEqualTo(there.metresTo(here)).isBetween(0L, HALF_THE_EARTH);
        assertThat(here.metresTo(here)).isZero();
    }

    @ParameterizedTest
    @ValueSource(doubles = {-90.1, 90.1, Double.NaN, Double.POSITIVE_INFINITY})
    void refusesPlacesThatAreNotOnEarth(double latitude) {
        assertThatThrownBy(() -> new Place("Nowhere", "DE", latitude, 0)).isInstanceOf(InvalidPayment.class);
    }
}
