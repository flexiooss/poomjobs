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
import java.time.temporal.ChronoUnit;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

public class RunnerCleanerTest {

    static private final LocalDateTime NOW = LocalDateTime.of(2026, 12, 9, 10, 0, 0);

    private final Repository<RunnerValue, RunnerQuery> runners = RunnerRepository.createInMemory();
    private final RunnerCleaner cleaner = new RunnerCleaner(this.runners, 12, ChronoUnit.DAYS, () -> NOW, 10);

    @Test
    public void whenNoRunner__thenNoChange() throws Exception {
        assertThat(this.cleaner.cleanup(), is(0));

        assertThat(this.runners.all(0, 0).total(), is(0L));
    }

    @Test
    public void givenOneRunner__whenRunnerIsRunning__thenNoChange() throws Exception {
        this.runners.create(this.runner(Runtime.Status.RUNNING, NOW.minusDays(42), NOW.minusDays(43)));

        this.cleaner.cleanup();

        assertThat(this.runners.all(0, 0).total(), is(1L));
    }

    @Test
    public void givenOneRunner__whenRunnerIsIdle__thenNoChange() throws Exception {
        this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusDays(42), NOW.minusDays(43)));

        this.cleaner.cleanup();

        assertThat(this.runners.all(0, 0).total(), is(1L));
    }

    @Test
    public void givenOneRunner__whenRunnerIsDisconnected_andLastPingAfterKeptDelay__thenNoChange() throws Exception {
        this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(10), NOW.minusDays(43)));

        this.cleaner.cleanup();

        assertThat(this.runners.all(0, 0).total(), is(1L));
    }

    @Test
    public void givenOneRunner__whenRunnerIsDisconnected_andLastPingBeforeKeptDelay__thenCleanup() throws Exception {
        this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(42), NOW.minusDays(43)));

        assertThat(this.cleaner.cleanup(), is(1));

        assertThat(this.runners.all(0, 0).total(), is(0L));
    }

    @Test
    public void givenDisconnectedRunner__whenNoLastPing_andCreatedBeforeKeptDelay__thenCleanup() throws Exception {
        this.runners.create(this.runner(Runtime.Status.DISCONNECTED, null, NOW.minusDays(42)));

        assertThat(this.cleaner.cleanup(), is(1));

        assertThat(this.runners.all(0, 0).total(), is(0L));
    }

    @Test
    public void givenManyRunners__whenCleaning__thenOnlyOldDisconnectedDeleted() throws Exception {
        Entity<RunnerValue>[] kept = new Entity[4];
        for (int i = 0; i < 25; i++) {
            this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(20 + i), NOW.minusDays(60)));
        }
        kept[0] = this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(1), NOW.minusDays(60)));
        kept[1] = this.runners.create(this.runner(Runtime.Status.IDLE, NOW.minusDays(42), NOW.minusDays(60)));
        kept[2] = this.runners.create(this.runner(Runtime.Status.RUNNING, NOW.minusDays(42), NOW.minusDays(60)));
        kept[3] = this.runners.create(this.runner(Runtime.Status.DISCONNECTED, null, null));

        assertThat(this.cleaner.cleanup(), is(25));

        assertThat(this.runners.all(0, 0).total(), is(4L));
        for (Entity<RunnerValue> runner : kept) {
            assertThat(this.runners.retrieve(runner.id()), is(notNullValue()));
        }
    }

    @Test
    public void givenFailingRepository__whenCleaning__thenErrorLoggedNotThrown() throws Exception {
        assertThat(new RunnerCleaner(new MockedRunnerRepository(), 12, ChronoUnit.DAYS, () -> NOW, 10).cleanup(), is(0));
    }

    @Test
    public void givenDeleteFailingForOneRunner__whenCleaning__thenOthersStillDeleted() throws Exception {
        Entity<RunnerValue> failing = this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(42), NOW.minusDays(43)));
        Entity<RunnerValue> other = this.runners.create(this.runner(Runtime.Status.DISCONNECTED, NOW.minusDays(42), NOW.minusDays(43)));
        Repository<RunnerValue, RunnerQuery> failingOnDelete = new DelegatingRunnerRepository(this.runners) {
            @Override
            public void delete(Entity<RunnerValue> entity) throws RepositoryException {
                if (entity.id().equals(failing.id())) {
                    throw new RepositoryException("boom");
                }
                super.delete(entity);
            }
        };

        assertThat(new RunnerCleaner(failingOnDelete, 12, ChronoUnit.DAYS, () -> NOW, 10).cleanup(), is(1));

        assertThat(this.runners.retrieve(failing.id()), is(notNullValue()));
        assertThat(this.runners.retrieve(other.id()), is(nullValue()));
    }

    private RunnerValue runner(Runtime.Status status, LocalDateTime lastPing, LocalDateTime created) {
        return RunnerValue.builder()
                .callback("http://runner:56859")
                .timeToLive(120_000L)
                .runtime(runtime -> runtime.status(status).lastPing(lastPing).created(created))
                .build();
    }
}
