package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.flows.FlowPublisher;
import io.mateu.baton.controlplane.application.out.repository.FlowRepository;
import io.mateu.baton.controlplane.domain.aggregates.flow.Flow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Makes what the engine runs match the flow catalogue: every enabled flow published, every other
 * one withdrawn, and each flow told how its publication went.
 *
 * <p>Always the whole set (see {@link FlowPublisher}), so one publication fixes whatever an earlier
 * failed one left behind. One at a time: two saves in quick succession publish twice, in order,
 * and the second sees both.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PublishFlowsUseCase {

    final FlowRepository repository;
    final FlowDefinitions definitions;
    final FlowPublisher publisher;
    final Clock clock = Clock.systemDefaultZone();

    /**
     * In a transaction of its own: it runs after the change that triggered it has committed, when
     * the triggering transaction can no longer take writes.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public synchronized FlowPublisher.Result publishAll(String reason) {
        var flows = repository.findAll().stream()
                .sorted(Comparator.comparing(f -> f.getId().value()))
                .toList();
        var live = flows.stream().filter(Flow::isUsable).toList();
        var now = LocalDateTime.now(clock);
        try {
            var files = live.stream()
                    .map(f -> new FlowPublisher.FlowFile(f.getId().value(), definitions.toYaml(f.getDefinition())))
                    .toList();
            var result = publisher.publish(files);
            for (var flow : flows) {
                var before = flow.getPublication();
                if (!flow.isUsable()) {
                    if (before.revision() == null && !before.failed()) {
                        continue;
                    }
                    flow.withdrawn();
                } else if (result.warning() != null) {
                    flow.published(result.revision(), now);
                    flow.publicationFailed(result.warning(), now);
                } else if (result.changed() || !before.published()
                        || !Objects.equals(before.revision(), result.revision())) {
                    flow.published(result.revision(), now);
                } else {
                    continue;
                }
                repository.save(flow);
            }
            log.info("Flows published ({}): {} live, revision {}{}", reason, live.size(), result.revision(),
                    result.changed() ? "" : " (unchanged)");
            return result;
        } catch (RuntimeException e) {
            log.error("Flows could not be published ({}): {}", reason, e.getMessage());
            for (var flow : live) {
                flow.publicationFailed(e.getMessage(), now);
                repository.save(flow);
            }
            return new FlowPublisher.Result(null, false, e.getMessage());
        }
    }

    /** The flows as they stand, for a caller that wants to report on them. */
    public List<Flow> flows() {
        return repository.findAll();
    }
}
