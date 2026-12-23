package org.codingmatters.poom.pattern.execution.pool;

import org.codingmatters.poom.jobs.runner.service.execution.pool.JobProcessingPoolManager;
import org.codingmatters.poom.jobs.runner.service.jobs.JobManager;
import org.codingmatters.poom.runner.JobContextSetup;
import org.codingmatters.poom.runner.JobProcessor;
import org.codingmatters.poom.runner.exception.FailedJobTerminationException;
import org.codingmatters.poom.runner.exception.JobProcessingException;
import org.codingmatters.poomjobs.api.JobCollectionGetRequest;
import org.codingmatters.poomjobs.api.JobCollectionGetResponse;
import org.codingmatters.poomjobs.api.JobResourcePatchRequest;
import org.codingmatters.poomjobs.api.JobResourcePatchResponse;
import org.codingmatters.poomjobs.api.PoomjobsJobRegistryAPIHandlers;
import org.codingmatters.poomjobs.api.RunningJobPutRequest;
import org.codingmatters.poomjobs.api.types.Job;
import org.codingmatters.poomjobs.api.types.job.Status;
import org.codingmatters.poomjobs.client.PoomjobsJobRegistryAPIHandlersClient;
import org.junit.After;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * A job may be created while the registry wrongly believes that every runner is busy : it is then pending in the
 * registry and never proposed to a runner. A runner with a free slot must end up picking it by itself.
 */
public class ForgottenPendingJobTest {

    static private final long PICK_UP_TIMEOUT_MS = 3_000;
    /** the runner is expected to look for pending jobs at least every 30 seconds */
    static private final long PERIODIC_PICK_UP_TIMEOUT_MS = 40_000;

    private final Map<String, Job> registry = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> started = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> canFinish = new ConcurrentHashMap<>();

    private JobProcessingPoolManager runner;

    @After
    public void tearDown() {
        this.canFinish.values().forEach(CountDownLatch::countDown);
        if (this.runner != null) {
            this.runner.stop(1_000);
        }
    }

    @Test
    public void givenOneSlot__whenJobPendingWithoutBeingProposed_andRunningJobFinishes__thenPendingJobIsPicked() throws Exception {
        this.startRunner(1);
        this.propose("running");
        this.createWithoutProposing("forgotten");

        this.finish("running");

        assertThat("forgotten job picked", this.isStartedWithin("forgotten", PICK_UP_TIMEOUT_MS), is(true));
    }

    @Test
    public void givenTwoSlots_andOnlyOneTaken__whenJobPendingWithoutBeingProposed_andRunningJobFinishes__thenPendingJobIsPicked() throws Exception {
        this.startRunner(2);
        this.propose("running");
        this.createWithoutProposing("forgotten");

        this.finish("running");

        assertThat("forgotten job picked", this.isStartedWithin("forgotten", PICK_UP_TIMEOUT_MS), is(true));
    }

    @Test
    public void givenOneSlot_andRunnerIsIdle__whenJobPendingWithoutBeingProposed__thenPendingJobIsPickedPeriodically() throws Exception {
        this.startRunner(1);
        this.createWithoutProposing("forgotten");

        assertThat("forgotten job picked", this.isStartedWithin("forgotten", PERIODIC_PICK_UP_TIMEOUT_MS), is(true));
    }

    private void startRunner(int slots) {
        PoomjobsJobRegistryAPIHandlersClient registryClient = new PoomjobsJobRegistryAPIHandlersClient(
                new PoomjobsJobRegistryAPIHandlers.Builder()
                        .jobCollectionGetHandler(this::pendingJobs)
                        .jobResourcePatchHandler(this::updateJob)
                        .build()
        );
        this.runner = new JobProcessingPoolManager(
                slots,
                new JobManager(registryClient, "runner", "category", new String[]{"job"}),
                (job, monitor) -> new BlockingProcessor(job),
                JobContextSetup.NOOP,
                "http://runner"
        );
        this.runner.start();
    }

    /** nominal case : the registry sees the runner as idle and gives it the job */
    private void propose(String jobId) throws InterruptedException {
        Job job = this.createWithoutProposing(jobId);
        this.runner.jobExecutionRequested(RunningJobPutRequest.builder().jobId(jobId).payload(job).build());
        assertThat(jobId + " started", this.isStartedWithin(jobId, PICK_UP_TIMEOUT_MS), is(true));
    }

    /** the registry sees every runner as busy : "no runner ready for job" */
    private Job createWithoutProposing(String jobId) {
        Job job = Job.builder().id(jobId).category("category").name("job")
                .status(Status.builder().run(Status.Run.PENDING).build())
                .build();
        this.started.put(jobId, new CountDownLatch(1));
        this.canFinish.put(jobId, new CountDownLatch(1));
        this.registry.put(jobId, job);
        return job;
    }

    private void finish(String jobId) {
        this.canFinish.get(jobId).countDown();
    }

    private boolean isStartedWithin(String jobId, long timeoutMs) throws InterruptedException {
        return this.started.get(jobId).await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private JobCollectionGetResponse pendingJobs(JobCollectionGetRequest request) {
        List<Job> pending = this.registry.values().stream()
                .filter(job -> job.status().run() == Status.Run.PENDING)
                .toList();
        return JobCollectionGetResponse.builder().status200(status -> status.payload(pending)).build();
    }

    private JobResourcePatchResponse updateJob(JobResourcePatchRequest request) {
        Job updated = this.registry.computeIfPresent(request.jobId(), (id, job) -> job.withStatus(
                Status.fromMap(request.payload().status().toMap()).build()
        ));
        return JobResourcePatchResponse.builder().status200(status -> status.payload(updated)).build();
    }

    private class BlockingProcessor implements JobProcessor {
        private final Job job;

        private BlockingProcessor(Job job) {
            this.job = job;
        }

        @Override
        public Job process() throws JobProcessingException {
            ForgottenPendingJobTest.this.started.get(this.job.id()).countDown();
            try {
                ForgottenPendingJobTest.this.canFinish.get(this.job.id()).await();
            } catch (InterruptedException e) {
                throw new JobProcessingException("interrupted", e);
            }
            return this.job.withStatus(Status.builder().run(Status.Run.DONE).exit(Status.Exit.SUCCESS).build());
        }

        @Override
        public void terminateFailedJob(Job job) throws FailedJobTerminationException {
        }
    }
}
