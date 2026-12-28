package dev.sievepoint.generator;

import dev.sievepoint.domain.Place;
import java.util.List;

final class Cities {

    static final List<Place> ALL = List.of(
            new Place("Amsterdam", "NL", 52.3676, 4.9041),
            new Place("Athens", "GR", 37.9838, 23.7275),
            new Place("Barcelona", "ES", 41.3874, 2.1686),
            new Place("Berlin", "DE", 52.5200, 13.4050),
            new Place("Brussels", "BE", 50.8503, 4.3517),
            new Place("Bucharest", "RO", 44.4268, 26.1025),
            new Place("Budapest", "HU", 47.4979, 19.0402),
            new Place("Copenhagen", "DK", 55.6761, 12.5683),
            new Place("Dublin", "IE", 53.3498, -6.2603),
            new Place("Hamburg", "DE", 53.5511, 9.9937),
            new Place("Helsinki", "FI", 60.1699, 24.9384),
            new Place("Krakow", "PL", 50.0647, 19.9450),
            new Place("Lisbon", "PT", 38.7223, -9.1393),
            new Place("Lyon", "FR", 45.7640, 4.8357),
            new Place("Madrid", "ES", 40.4168, -3.7038),
            new Place("Milan", "IT", 45.4642, 9.1900),
            new Place("Munich", "DE", 48.1351, 11.5820),
            new Place("Paris", "FR", 48.8566, 2.3522),
            new Place("Prague", "CZ", 50.0755, 14.4378),
            new Place("Rome", "IT", 41.9028, 12.4964),
            new Place("Sofia", "BG", 42.6977, 23.3219),
            new Place("Stockholm", "SE", 59.3293, 18.0686),
            new Place("Vienna", "AT", 48.2082, 16.3738),
            new Place("Warsaw", "PL", 52.2297, 21.0122));

    private Cities() {}
}
