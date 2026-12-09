package org.codingmatters.poomjobs.service.cleaners;

import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerQuery;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerValue;
import org.codingmatters.poom.services.domain.entities.Entity;
import org.codingmatters.poom.services.domain.entities.PagedEntityList;
import org.codingmatters.poom.services.domain.exceptions.RepositoryException;
import org.codingmatters.poom.services.domain.repositories.Repository;

/**
 * Dépôt délégant, à surcharger dans les tests pour simuler des erreurs ciblées.
 */
class DelegatingRunnerRepository implements Repository<RunnerValue, RunnerQuery> {

    private final Repository<RunnerValue, RunnerQuery> delegate;

    DelegatingRunnerRepository(Repository<RunnerValue, RunnerQuery> delegate) {
        this.delegate = delegate;
    }

    @Override
    public Entity<RunnerValue> create(RunnerValue withValue) throws RepositoryException {
        return this.delegate.create(withValue);
    }

    @Override
    public Entity<RunnerValue> retrieve(String id) throws RepositoryException {
        return this.delegate.retrieve(id);
    }

    @Override
    public Entity<RunnerValue> update(Entity<RunnerValue> entity, RunnerValue withValue) throws RepositoryException {
        return this.delegate.update(entity, withValue);
    }

    @Override
    public void delete(Entity<RunnerValue> entity) throws RepositoryException {
        this.delegate.delete(entity);
    }

    @Override
    public PagedEntityList<RunnerValue> all(long startIndex, long endIndex) throws RepositoryException {
        return this.delegate.all(startIndex, endIndex);
    }

    @Override
    public PagedEntityList<RunnerValue> search(RunnerQuery query, long startIndex, long endIndex) throws RepositoryException {
        return this.delegate.search(query, startIndex, endIndex);
    }
}
