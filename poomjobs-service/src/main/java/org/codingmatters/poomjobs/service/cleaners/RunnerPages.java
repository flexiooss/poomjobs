package org.codingmatters.poomjobs.service.cleaners;

import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerQuery;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerValue;
import org.codingmatters.poom.services.domain.entities.Entity;
import org.codingmatters.poom.services.domain.entities.PagedEntityList;
import org.codingmatters.poom.services.domain.exceptions.RepositoryException;
import org.codingmatters.poom.services.domain.repositories.Repository;

import java.time.LocalDateTime;
import java.util.LinkedList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Outils communs à l'expiration et au nettoyage des runners.
 */
class RunnerPages {

    /**
     * Parcourt toutes les pages de la requête et collecte les ids des runners retenus par le prédicat.
     * <p>
     * La collecte précède toute modification : changer ou supprimer des runners de l'ensemble filtré pendant la
     * pagination ferait sauter des entrées.
     */
    static List<String> collectIds(Repository<RunnerValue, RunnerQuery> repository, RunnerQuery query, int pageSize, Predicate<RunnerValue> retained) throws RepositoryException {
        List<String> ids = new LinkedList<>();
        long start = 0;
        while (true) {
            PagedEntityList<RunnerValue> page = repository.search(query, start, start + pageSize - 1);
            if (page == null || page.isEmpty()) {
                break;
            }
            for (Entity<RunnerValue> entity : page) {
                if (entity.value() != null && retained.test(entity.value())) {
                    ids.add(entity.id());
                }
            }
            start += page.size();
            if (start >= page.total()) {
                break;
            }
        }
        return ids;
    }

    /**
     * Date du dernier signe de vie : le dernier ping, à défaut la date de création, sinon null.
     */
    static LocalDateTime lastSeen(RunnerValue runner) {
        if (runner.runtime() == null) {
            return null;
        }
        return runner.runtime().lastPing() != null ? runner.runtime().lastPing() : runner.runtime().created();
    }
}
