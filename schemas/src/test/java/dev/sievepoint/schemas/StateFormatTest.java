package dev.sievepoint.schemas;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.avro.SchemaNormalization;
import org.junit.jupiter.api.Test;

class StateFormatTest {

    /**
     * If this fails, engines cannot read the state that they have. Teach {@link StateFormat} the schema of before, and
     * then change the number.
     */
    @Test
    void theStoredFormatIsTheOneOfTheVersionBefore() {
        assertThat(Long.toHexString(SchemaNormalization.parsingFingerprint64(StoredPayment.getClassSchema())))
                .isEqualTo("5e1ce52440b0ddeb");
        assertThat(Long.toHexString(SchemaNormalization.parsingFingerprint64(StoredProfile.getClassSchema())))
                .isEqualTo("f4b065c3690cf440");
    }
}
