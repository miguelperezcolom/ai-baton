package io.mateu.baton.controlplane.infra.out.flows;

import io.mateu.baton.controlplane.application.usecases.flow.FlowsChanged;
import io.mateu.baton.controlplane.application.usecases.flow.PublishFlowsUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * When flows are published: after every committed change to the catalogue, and once at startup so
 * a fresh repository volume (or one an earlier failure left behind) is brought up to date.
 */
@Component
@RequiredArgsConstructor
public class FlowPublicationTrigger {

    final PublishFlowsUseCase publish;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChange(FlowsChanged event) {
        publish.publishAll(event.reason());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        publish.publishAll("startup");
    }
}
