package org.codingmatters.poomjobs.service.cleaners;

import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerCriteria;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerQuery;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerValue;
import org.codingmatters.poom.poomjobs.domain.values.runners.runnervalue.Runtime;
import org.codingmatters.poom.services.domain.entities.Entity;
import org.codingmatters.poom.services.domain.exceptions.RepositoryException;
import org.codingmatters.poom.services.domain.repositories.Repository;
import org.codingmatters.poom.services.logging.CategorizedLogger;
import org.codingmatters.poom.services.support.date.UTC;

import java.time.LocalDateTime;
import java.time.temporal.TemporalUnit;
import java.util.List;
import java.util.function.Supplier;

/**
 * Supprime les runners DISCONNECTED dont le dernier ping (à défaut, la date de création) est plus ancien que
 * <code>kept</code> <code>keptUnit</code>.
 * <p>
 * Les dépôts de runners ne filtrent que par compétences et statut (RunnerQuery) : la date est donc vérifiée runner par
 * runner. N'émet jamais d'exception : les erreurs du dépôt sont journalisées.
 */
public class RunnerCleaner {

    static private final CategorizedLogger log = CategorizedLogger.getLogger(RunnerCleaner.class);

    private final Repository<RunnerValue, RunnerQuery> runnerRepository;
    private final long kept;
    private final TemporalUnit keptUnit;
    private final Supplier<LocalDateTime> now;
    private final int pageSize;

    public RunnerCleaner(Repository<RunnerValue, RunnerQuery> runnerRepository, long kept, TemporalUnit keptUnit) {
        this(runnerRepository, kept, keptUnit, UTC::now, RunnerExpiration.DEFAULT_PAGE_SIZE);
    }

    public RunnerCleaner(Repository<RunnerValue, RunnerQuery> runnerRepository, long kept, TemporalUnit keptUnit, Supplier<LocalDateTime> now, int pageSize) {
        if (pageSize <= 0) {
            throw new IllegalArgumentException("page size must be positive, was " + pageSize);
        }
        this.runnerRepository = runnerRepository;
        this.kept = kept;
        this.keptUnit = keptUnit;
        this.now = now;
        this.pageSize = pageSize;
    }

    /**
     * Supprime les runners DISCONNECTED anciens.
     *
     * @return le nombre de runners supprimés
     */
    public int cleanup() {
        try {
            LocalDateTime limit = this.now.get().minus(this.kept, this.keptUnit);
            List<String> candidates;
            try {
                candidates = RunnerPages.collectIds(
                        this.runnerRepository,
                        RunnerQuery.builder().criteria(RunnerCriteria.builder().runtimeStatus(Runtime.Status.DISCONNECTED.name()).build()).build(),
                        this.pageSize,
                        runner -> this.isOld(runner, limit)
                );
            } catch (RepositoryException e) {
                log.error("[GRAVE] runner cleanup - failed searching disconnected runners", e);
                return 0;
            }

            int deleted = 0;
            for (String id : candidates) {
                try {
                    Entity<RunnerValue> entity = this.runnerRepository.retrieve(id);
                    /* re-vérifié sur la valeur fraîche : le runner a pu se reconnecter entre-temps */
                    if (entity != null
                            && entity.value().runtime() != null
                            && entity.value().runtime().status() == Runtime.Status.DISCONNECTED
                            && this.isOld(entity.value(), limit)) {
                        this.runnerRepository.delete(entity);
                        deleted++;
                    }
                } catch (RepositoryException e) {
                    log.error("[GRAVE] runner cleanup - failed deleting runner " + id, e);
                }
            }
            if (deleted > 0) {
                log.info("runner cleanup - {} disconnected runner(s) deleted (last seen before {})", deleted, limit);
            } else {
                log.debug("runner cleanup - no disconnected runner to delete");
            }
            return deleted;
        } catch (RuntimeException e) {
            log.error("[GRAVE] runner cleanup - unexpected error cleaning runners", e);
            return 0;
        }
    }

    private boolean isOld(RunnerValue runner, LocalDateTime limit) {
        LocalDateTime lastSeen = RunnerPages.lastSeen(runner);
        return lastSeen != null && lastSeen.isBefore(limit);
    }
}
