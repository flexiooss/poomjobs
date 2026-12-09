package org.codingmatters.poomjobs.service.cleaners;

import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerQuery;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerValue;
import org.codingmatters.poom.services.domain.repositories.Repository;
import org.codingmatters.poom.services.logging.CategorizedLogger;

import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalUnit;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Maintenance périodique du registre des runners : expiration des runners qui ne pinguent plus
 * ({@link RunnerExpiration}, chaque minute) et suppression des runners DISCONNECTED anciens ({@link RunnerCleaner},
 * chaque heure).
 * <p>
 * Usage :
 * <pre>
 * RunnerRegistryMaintenance maintenance = RunnerRegistryMaintenance.withDefaults(runnerRepository);
 * maintenance.start(scheduler);
 * ...
 * maintenance.stop();
 * </pre>
 * L'exécuteur fourni n'est pas arrêté par {@link #stop()} : il reste à la charge de l'appelant.
 */
public class RunnerRegistryMaintenance {

    static private final CategorizedLogger log = CategorizedLogger.getLogger(RunnerRegistryMaintenance.class);

    static public final long DEFAULT_DISCONNECTED_KEPT_DAYS = 7L;

    static public final long EXPIRATION_PERIOD_SECONDS = 60L;
    static public final long CLEANUP_INITIAL_DELAY_SECONDS = 120L;
    static public final long CLEANUP_PERIOD_SECONDS = 3600L;

    /**
     * Marge 3 × ttl pour l'expiration, runners DISCONNECTED conservés 7 jours.
     */
    static public RunnerRegistryMaintenance withDefaults(Repository<RunnerValue, RunnerQuery> runnerRepository) {
        return new RunnerRegistryMaintenance(runnerRepository, RunnerExpiration.DEFAULT_MARGIN, DEFAULT_DISCONNECTED_KEPT_DAYS, ChronoUnit.DAYS);
    }

    private final RunnerExpiration expiration;
    private final RunnerCleaner cleaner;

    private ScheduledFuture<?> expirationTask;
    private ScheduledFuture<?> cleanupTask;

    public RunnerRegistryMaintenance(Repository<RunnerValue, RunnerQuery> runnerRepository, long expirationMargin, long disconnectedKept, TemporalUnit disconnectedKeptUnit) {
        this(new RunnerExpiration(runnerRepository, expirationMargin), new RunnerCleaner(runnerRepository, disconnectedKept, disconnectedKeptUnit));
    }

    public RunnerRegistryMaintenance(RunnerExpiration expiration, RunnerCleaner cleaner) {
        this.expiration = expiration;
        this.cleaner = cleaner;
    }

    /**
     * Planifie l'expiration (première exécution après une minute, puis chaque minute) et le nettoyage (après deux
     * minutes, puis chaque heure). Le premier passage est différé pour laisser aux runners vivants le temps de pinguer
     * après un redémarrage du registre.
     */
    public synchronized RunnerRegistryMaintenance start(ScheduledExecutorService scheduler) {
        this.stop();
        this.expirationTask = scheduler.scheduleWithFixedDelay(this.expiration::expire, EXPIRATION_PERIOD_SECONDS, EXPIRATION_PERIOD_SECONDS, TimeUnit.SECONDS);
        this.cleanupTask = scheduler.scheduleWithFixedDelay(this.cleaner::cleanup, CLEANUP_INITIAL_DELAY_SECONDS, CLEANUP_PERIOD_SECONDS, TimeUnit.SECONDS);
        log.info("runner registry maintenance started (expiration every {}s, cleanup every {}s)", EXPIRATION_PERIOD_SECONDS, CLEANUP_PERIOD_SECONDS);
        return this;
    }

    /**
     * Annule les tâches planifiées, sans arrêter l'exécuteur.
     */
    public synchronized void stop() {
        if (this.expirationTask != null) {
            this.expirationTask.cancel(false);
            this.expirationTask = null;
        }
        if (this.cleanupTask != null) {
            this.cleanupTask.cancel(false);
            this.cleanupTask = null;
        }
    }

    public RunnerExpiration expiration() {
        return this.expiration;
    }

    public RunnerCleaner cleaner() {
        return this.cleaner;
    }
}
