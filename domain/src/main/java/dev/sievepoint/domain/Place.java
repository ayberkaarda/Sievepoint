package dev.sievepoint.domain;

/** Where somebody paid. */
public record Place(String city, String country, double latitude, double longitude) {

    private static final double EARTH_RADIUS_METRES = 6_371_008.8;

    public Place {
        Checks.text("city", city, 100);
        if (country == null || !country.matches("[A-Z]{2}")) {
            throw new InvalidPayment("country must be two capital letters");
        }
        // Written this way round, a value that is not a number fails too.
        if (!(latitude >= -90 && latitude <= 90) || !(longitude >= -180 && longitude <= 180)) {
            throw new InvalidPayment("latitude or longitude is out of range");
        }
    }

    /**
     * Along the surface of a sphere, in whole metres. StrictMath gives the same bits on every computer, so a replay
     * elsewhere cannot come to another decision.
     */
    public long metresTo(Place other) {
        double fromLatitude = StrictMath.toRadians(latitude);
        double toLatitude = StrictMath.toRadians(other.latitude);
        double sinLatitude = StrictMath.sin((toLatitude - fromLatitude) / 2);
        double sinLongitude = StrictMath.sin(StrictMath.toRadians(other.longitude - longitude) / 2);
        double half = sinLatitude * sinLatitude
                + StrictMath.cos(fromLatitude) * StrictMath.cos(toLatitude) * sinLongitude * sinLongitude;
        return StrictMath.round(2 * EARTH_RADIUS_METRES * StrictMath.asin(StrictMath.sqrt(StrictMath.min(1, half))));
    }
}
