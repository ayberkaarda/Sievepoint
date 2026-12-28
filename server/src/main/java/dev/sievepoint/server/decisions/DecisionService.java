package dev.sievepoint.server.decisions;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.FraudLabel;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stores a decision together with everything that follows from it. */
@Service
class DecisionService {

    private final DecisionStore decisions;
    private final ShadowStore shadows;

    DecisionService(DecisionStore decisions, ShadowStore shadows) {
        this.decisions = decisions;
        this.shadows = shadows;
    }

    @Transactional
    void add(List<Decision> batch) {
        List<Decision> added = decisions.add(batch);
        shadows.add(added);
    }

    @Transactional
    void label(List<FraudLabel> labels) {
        shadows.label(labels);
    }
}
