package dev.sievepoint.server.decisions;

import dev.sievepoint.schemas.Decision;
import dev.sievepoint.schemas.FraudLabel;
import dev.sievepoint.server.cases.CaseService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stores a decision together with everything that follows from it. */
@Service
class DecisionService {

    private final DecisionStore decisions;
    private final ShadowStore shadows;
    private final CaseService cases;

    DecisionService(DecisionStore decisions, ShadowStore shadows, CaseService cases) {
        this.decisions = decisions;
        this.shadows = shadows;
        this.cases = cases;
    }

    @Transactional
    void add(List<Decision> batch) {
        List<Decision> added = decisions.add(batch);
        shadows.add(added);
        cases.open(added);
    }

    @Transactional
    void label(List<FraudLabel> labels) {
        shadows.label(labels);
    }
}
