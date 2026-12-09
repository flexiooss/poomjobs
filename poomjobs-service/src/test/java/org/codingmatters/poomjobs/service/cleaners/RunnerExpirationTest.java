package org.codingmatters.poomjobs.service.cleaners;

import org.codingmatters.poom.poomjobs.domain.runners.repositories.RunnerRepository;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerQuery;
import org.codingmatters.poom.poomjobs.domain.values.runners.RunnerValue;
import org.codingmatters.poom.poomjobs.domain.values.runners.runnervalue.Runtime;
import org.codingmatters.poom.services.domain.entities.Entity;
import org.codingmatters.poom.services.domain.exceptions.RepositoryException;
import org.codingmatters.poom.services.domain.repositories.Repository;
import org.codingmatters.poomjobs.service.handlers.mocks.MockedRunnerRepository;
import org.junit.Test;

import java.time.LocalDateTime;
import java.util.LinkedList;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

public class RunnerExpirationTest {

    static private final LocalDateTime NOW = LocalDateTime.of(2026, 12, 9, 10, 0, 0);
    static private final long TTL = 120_000L;

    private final Repository<RunnerValue, RunnerQuery> runners = RunnerRepository.createInMemory();
    private final RunnerExpiration expiration = new RunnerExpiration(this.runners, 3, () -> NOW, 10);

    @Test
    public void whenNoRunner__thenNothingExpired() throws Exception {
        assertThat(this.expiration.expire(), is(0));
    }

    @Test
    public void givenIdleRunner__whenLastPingOlderThanMarginTimesTtl__thenDisconnected() throws Exception {
        Entity<RunnerValue> runner = this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusMinutes(7), NOW.minusDays(1), TTL));

        assertThat(this.expiration.expire(), is(1));

        RunnerValue value = this.runners.retrieve(runner.id()).value();
        assertThat(value.runtime().status(), is(Runtime.Status.DISCONNECTED));
        assertThat(value.withRuntime(value.runtime().withStatus(Runtime.Status.IDLE)), is(runner.value()));
    }

    @Test
    public void givenRunningRunner__whenLastPingOlderThanMarginTimesTtl__thenDisconnected() throws Exception {
        Entity<RunnerValue> runner = this.runners.create(this.runner(Runtime.Status.RUNNING, NOW.minusMinutes(7), NOW.minusDays(1), TTL));

        assertThat(this.expiration.expire(), is(1));

        assertThat(this.status(runner), is(Runtime.Status.DISCONNECTED));
    }

    @Test
    public void givenIdleAndRunningRunners__whenLastPingWithinMarginTimesTtl__thenUntouched() throws Exception {
        Entity<RunnerValue> idle = this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusMinutes(5), NOW.minusDays(1), TTL));
        Entity<RunnerValue> running = this.runners.create(this.runner(Runtime.Status.RUNNING, NOW.minusSeconds(10), NOW.minusDays(1), TTL));

        assertThat(this.expiration.expire(), is(0));

        assertThat(this.runners.retrieve(idle.id()).value(), is(idle.value()));
        assertThat(this.runners.retrieve(running.id()).value(), is(running.value()));
    }

    @Test
    public void givenDisconnectedRunner__whenLastPingOld__thenUntouched() throws Exception {
        Entity<RunnerValue> runner = this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(42), NOW.minusDays(43), TTL));

        assertThat(this.expiration.expire(), is(0));

        assertThat(this.runners.retrieve(runner.id()).value(), is(runner.value()));
        assertThat(this.runners.retrieve(runner.id()).version(), is(runner.version()));
    }

    @Test
    public void givenNoLastPing__whenCreatedOld__thenDisconnected() throws Exception {
        Entity<RunnerValue> runner = this.runners.create(this.runner(Runtime.Status.IDLE, null, NOW.minusMinutes(7), TTL));

        assertThat(this.expiration.expire(), is(1));

        assertThat(this.status(runner), is(Runtime.Status.DISCONNECTED));
    }

    @Test
    public void givenNoLastPing__whenCreatedRecently__thenUntouched() throws Exception {
        Entity<RunnerValue> runner = this.runners.create(this.runner(Runtime.Status.IDLE, null, NOW.minusMinutes(5), TTL));

        assertThat(this.expiration.expire(), is(0));

        assertThat(this.status(runner), is(Runtime.Status.IDLE));
    }

    @Test
    public void givenNoTtl__whenLastPingOld__thenSkipped() throws Exception {
        Entity<RunnerValue> runner = this.runners.create(this.runner(Runtime.Status.RUNNING, NOW.minusDays(42), NOW.minusDays(43), null));

        assertThat(this.expiration.expire(), is(0));

        assertThat(this.status(runner), is(Runtime.Status.RUNNING));
    }

    @Test
    public void givenMoreExpiredRunnersThanOnePage__whenExpiring__thenAllDisconnected() throws Exception {
        List<Entity<RunnerValue>> expired = new LinkedList<>();
        for (int i = 0; i < 35; i++) {
            expired.add(this.runners.create(this.runner(i % 2 == 0 ? Runtime.Status.IDLE : Runtime.Status.RUNNING, NOW.minusHours(1), NOW.minusDays(1), TTL)));
            this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusSeconds(30), NOW.minusDays(1), TTL));
        }

        assertThat(this.expiration.expire(), is(35));

        for (Entity<RunnerValue> runner : expired) {
            assertThat(this.status(runner), is(Runtime.Status.DISCONNECTED));
        }
        assertThat(this.runners.search(this.byStatus(Runtime.Status.IDLE), 0, 1000).total(), is(35L));
        assertThat(this.runners.search(this.byStatus(Runtime.Status.RUNNING), 0, 1000).total(), is(0L));
    }

    @Test
    public void givenFailingRepository__whenExpiring__thenErrorLoggedNotThrown() throws Exception {
        assertThat(new RunnerExpiration(new MockedRunnerRepository(), 3, () -> NOW, 10).expire(), is(0));
    }

    @Test
    public void givenUpdateFailingForOneRunner__whenExpiring__thenOthersStillExpired() throws Exception {
        Entity<RunnerValue> failing = this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusHours(1), NOW.minusDays(1), TTL));
        Entity<RunnerValue> other = this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusHours(1), NOW.minusDays(1), TTL));
        Repository<RunnerValue, RunnerQuery> failingOnUpdate = new DelegatingRunnerRepository(this.runners) {
            @Override
            public Entity<RunnerValue> update(Entity<RunnerValue> entity, RunnerValue withValue) throws RepositoryException {
                if (entity.id().equals(failing.id())) {
                    throw new RepositoryException("boom");
                }
                return super.update(entity, withValue);
            }
        };

        assertThat(new RunnerExpiration(failingOnUpdate, 3, () -> NOW, 10).expire(), is(1));

        assertThat(this.status(failing), is(Runtime.Status.IDLE));
        assertThat(this.status(other), is(Runtime.Status.DISCONNECTED));
    }

    private RunnerValue runner(Runtime.Status status, LocalDateTime lastPing, LocalDateTime created, Long ttl) {
        return RunnerValue.builder()
                .callback("http://runner:56859")
                .timeToLive(ttl)
                .competencies(competencies -> competencies.categories("cat").names("name"))
                .runtime(runtime -> runtime.status(status).lastPing(lastPing).created(created))
                .build();
    }

    private Runtime.Status status(Entity<RunnerValue> runner) throws RepositoryException {
        return this.runners.retrieve(runner.id()).value().runtime().status();
    }

    private RunnerQuery byStatus(Runtime.Status status) {
        return RunnerQuery.builder().criteria(org.codingmatters.poom.poomjobs.domain.values.runners.RunnerCriteria.builder().runtimeStatus(status.name()).build()).build();
    }
}
