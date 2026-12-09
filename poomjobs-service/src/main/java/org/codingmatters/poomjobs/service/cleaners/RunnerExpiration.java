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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

/**
 * Expire les runners qui ne pinguent plus.
 * <p>
 * Un runner s'enregistre avec un <code>timeToLive</code> (ms) et pingue le registre (PATCH de son statut) à peu près
 * toutes les <code>timeToLive</code> ms. Un runner tué ou planté ne passe jamais par l'arrêt propre qui le déclare
 * DISCONNECTED : sans expiration, il garde indéfiniment son dernier statut (IDLE ou RUNNING).
 * <p>
 * À chaque exécution, les runners IDLE puis RUNNING dont le dernier ping (à défaut, la date de création) est plus
 * ancien que <code>now - margin × timeToLive</code> passent DISCONNECTED (seul le statut change). Les runners sans
 * <code>timeToLive</code> sont ignorés.
 * <p>
 * Un runner vivant expiré à tort (ping retardé) se remet de lui-même IDLE / RUNNING au ping suivant : le PATCH
 * remplace le statut sans contrôle de transition.
 * <p>
 * N'émet jamais d'exception : les erreurs du dépôt sont journalisées.
 */
public class RunnerExpiration {

    static private final CategorizedLogger log = CategorizedLogger.getLogger(RunnerExpiration.class);

    static public final long DEFAULT_MARGIN = 3L;
    static public final int DEFAULT_PAGE_SIZE = 100;

    static private final Runtime.Status[] EXPIRABLE_STATUSES = {Runtime.Status.IDLE, Runtime.Status.RUNNING};

    private final Repository<RunnerValue, RunnerQuery> runnerRepository;
    private final long margin;
    private final Supplier<LocalDateTime> now;
    private final int pageSize;

    public RunnerExpiration(Repository<RunnerValue, RunnerQuery> runnerRepository) {
        this(runnerRepository, DEFAULT_MARGIN);
    }

    public RunnerExpiration(Repository<RunnerValue, RunnerQuery> runnerRepository, long margin) {
        this(runnerRepository, margin, UTC::now, DEFAULT_PAGE_SIZE);
    }

    public RunnerExpiration(Repository<RunnerValue, RunnerQuery> runnerRepository, long margin, Supplier<LocalDateTime> now, int pageSize) {
        if (margin <= 0) {
            throw new IllegalArgumentException("margin must be positive, was " + margin);
        }
        if (pageSize <= 0) {
            throw new IllegalArgumentException("page size must be positive, was " + pageSize);
        }
        this.runnerRepository = runnerRepository;
        this.margin = margin;
        this.now = now;
        this.pageSize = pageSize;
    }

    /**
     * Passe DISCONNECTED les runners expirés.
     *
     * @return le nombre de runners expirés
     */
    public int expire() {
        try {
            LocalDateTime now = this.now.get();
            int expired = 0;
            for (Runtime.Status status : EXPIRABLE_STATUSES) {
                expired += this.expire(status, now);
            }
            if (expired > 0) {
                log.info("runner expiration - {} runner(s) expired (no ping for more than {} x ttl), set to DISCONNECTED", expired, this.margin);
            } else {
                log.debug("runner expiration - no expired runner");
            }
            return expired;
        } catch (RuntimeException e) {
            log.error("[GRAVE] runner expiration - unexpected error expiring runners", e);
            return 0;
        }
    }

    private int expire(Runtime.Status status, LocalDateTime now) {
        List<String> candidates;
        try {
            /*
             * on collecte d'abord les ids : modifier le statut pendant la pagination retirerait des entrées de
             * l'ensemble filtré et décalerait les pages suivantes.
             */
            candidates = RunnerPages.collectIds(
                    this.runnerRepository,
                    RunnerQuery.builder().criteria(RunnerCriteria.builder().runtimeStatus(status.name()).build()).build(),
                    this.pageSize,
                    runner -> this.isExpired(runner, now)
            );
        } catch (RepositoryException e) {
            log.error("[GRAVE] runner expiration - failed searching " + status + " runners", e);
            return 0;
        }

        int expired = 0;
        for (String id : candidates) {
            try {
                Entity<RunnerValue> entity = this.runnerRepository.retrieve(id);
                /* re-vérifié sur la valeur fraîche : le runner a pu pinguer entre-temps */
                if (entity != null && this.isExpirable(entity.value()) && this.isExpired(entity.value(), now)) {
                    RunnerValue value = entity.value();
                    this.runnerRepository.update(entity, value.withRuntime(value.runtime().withStatus(Runtime.Status.DISCONNECTED)));
                    log.debug("runner expiration - runner {} expired ({}, last ping {}, ttl {}ms)", id, status, value.runtime().lastPing(), value.timeToLive());
                    expired++;
                }
            } catch (RepositoryException e) {
                log.error("[GRAVE] runner expiration - failed expiring runner " + id, e);
            }
        }
        return expired;
    }

    private boolean isExpirable(RunnerValue runner) {
        return runner.runtime() != null
                && (runner.runtime().status() == Runtime.Status.IDLE || runner.runtime().status() == Runtime.Status.RUNNING);
    }

    private boolean isExpired(RunnerValue runner, LocalDateTime now) {
        if (runner.timeToLive() == null || runner.timeToLive() <= 0) {
            return false;
        }
        LocalDateTime reference = RunnerPages.lastSeen(runner);
        if (reference == null) {
            return false;
        }
        return reference.isBefore(now.minus(this.margin * runner.timeToLive(), ChronoUnit.MILLIS));
    }
}
