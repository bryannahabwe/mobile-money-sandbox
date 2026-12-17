package io.github.bryannahabwe.momo;

import io.github.bryannahabwe.momo.payment.StatusChecker;
import io.github.bryannahabwe.momo.reconciliation.ReconciliationService;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** The only place that knows about time-based triggers. Tests switch it off and call the services. */
@Configuration
@EnableScheduling
@ConditionalOnBooleanProperty("momo.jobs.enabled")
class Jobs {

    private final StatusChecker statusChecker;
    private final ReconciliationService reconciliation;

    Jobs(StatusChecker statusChecker, ReconciliationService reconciliation) {
        this.statusChecker = statusChecker;
        this.reconciliation = reconciliation;
    }

    @Scheduled(fixedDelayString = "${momo.jobs.status-check-every}")
    void checkPendingPayments() {
        statusChecker.checkDuePayments();
    }

    @Scheduled(cron = "${momo.jobs.reconciliation-cron}", zone = "UTC")
    void reconcileYesterday() {
        reconciliation.reconcile(LocalDate.now(ZoneOffset.UTC).minusDays(1));
    }
}
