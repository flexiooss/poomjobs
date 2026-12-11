package org.codingmatters.tasks.support.jobs;

import org.codingmatters.poom.runner.JobProcessor;
import org.codingmatters.poom.runner.exception.FailedJobTerminationException;
import org.codingmatters.poom.runner.exception.JobProcessingException;
import org.codingmatters.poom.services.logging.CategorizedLogger;
import org.codingmatters.poomjobs.api.types.Job;
import org.codingmatters.tasks.api.TaskEntityGetRequest;
import org.codingmatters.tasks.api.TaskEntityGetResponse;
import org.codingmatters.tasks.api.types.Task;
import org.codingmatters.tasks.api.types.TaskStatusChange;
import org.codingmatters.tasks.client.TaskApiClient;
import org.codingmatters.tasks.context.TaskContext;
import org.codingmatters.tasks.support.jobs.notifier.ClientTaskNotifier;
import org.codingmatters.value.objects.values.ObjectValue;
import org.codingmatters.value.objects.values.casts.ValueObjectCaster;
import org.codingmatters.value.objects.values.casts.reflect.ValueObjectReflectCaster;

import java.io.IOException;
import java.util.LinkedList;
import java.util.List;
import java.util.function.Function;

public abstract class TaskJobProcessor<Param, Result> implements JobProcessor {
    static private final CategorizedLogger log = CategorizedLogger.getLogger(TaskJobProcessor.class);

    private final ValueObjectReflectCaster<ObjectValue, Param> paramCaster;
    private final ValueObjectReflectCaster<Result, ObjectValue> resultCaster;

    protected final Job job;
    private final Function<String, TaskApiClient> taskClientProvider;

    public TaskJobProcessor(Job job, Function<String, TaskApiClient> taskClientProvider, Class<Param> paramClass, Class<Result> resultClass) throws ValueObjectCaster.ValueObjectUncastableException {
        this.job = job;
        this.taskClientProvider = taskClientProvider;
        this.paramCaster = new ValueObjectReflectCaster<ObjectValue, Param>(ObjectValue.class, paramClass);
        this.resultCaster = new ValueObjectReflectCaster<Result, ObjectValue>(resultClass, ObjectValue.class);
    }

    protected abstract TaskProcessor<Param, Result> taskProcessor() throws JobProcessingException;

    @Override
    public Job process() throws JobProcessingException {
        TaskApiClient taskClient = this.taskClientProvider.apply(this.job.arguments().get(1));
        Task task = this.task(taskClient, job);
        ExtendedTaskNotifier notifier = new ClientTaskNotifier(taskClient, task);
        TaskContext.setupLog(notifier);

        TaskProcessor<Param, Result> processor = this.taskProcessor();

        notifier.updateRunStatus(TaskStatusChange.Run.RUNNING);
        Param param;
        try {
            param = this.paramCaster.cast(task.params());
        } catch (ValueObjectCaster.ValueObjectCastException e) {
            log.error("[GRAVE] error casting task param", e);
            return this.failure(notifier);
        }

        try {
            List<String> args = new LinkedList<>();
            for (int i = 2; i < this.job.arguments().size(); i++) {
                args.add(this.job.arguments().get(i));
            }
            Result result = processor.process(task.id(), param, notifier, args.toArray(new String[0]));
            ObjectValue resultObject;
            try {
                resultObject = this.resultCaster.cast(result);
            } catch (ValueObjectCaster.ValueObjectCastException e) {
                log.error("[GRAVE] error casting task result", e);
                return this.failure(notifier);
            }
            return this.success(notifier, resultObject);
        } catch (TaskProcessor.TaskFailure e) {
            log.error("task failure : " + task, e);
            return this.failure(notifier);
        }
    }

    @Override
    public void terminateFailedJob(Job job) throws FailedJobTerminationException {
        // Un nettoyage qui rate ne doit pas empêcher la task d'être marquée en échec : sans quoi
        // elle resterait en cours pour toujours aux yeux de celui qui l'a lancée. D'où Exception,
        // et non la seule JobProcessingException : le nettoyage est du code métier, il peut lever
        // n'importe quoi.
        try {
            TaskProcessor<Param, Result> processor = this.taskProcessor();
            processor.terminateFailedJob(job);
        } catch (Exception e) {
            log.error("Could not terminate task from processor", e);
        }

        try {
            TaskApiClient taskClient = this.taskClientProvider.apply(this.job.arguments().get(1));
            Task task = this.task(taskClient, job);
            ExtendedTaskNotifier notifier = new ClientTaskNotifier(taskClient, task);
            notifier.failure();
        } catch (JobProcessingException e) {
            throw new FailedJobTerminationException("Error terminating failed task [" + job.id() + "]", e);
        }
    }

    private Task task(TaskApiClient taskClient, Job job) throws JobProcessingException {
        try {
            TaskEntityGetResponse response = taskClient.taskCollection().taskEntity().get(TaskEntityGetRequest.builder()
                    .taskId(job.arguments().get(0))
                    .build());
            if (response.opt().status200().isEmpty()) {
                throw new JobProcessingException("no task for job : " + job);
            }
            return response.status200().payload();
        } catch (IOException e) {
            throw new JobProcessingException("failed reaching task api for job : " + job);
        }
    }


    protected Job success(ExtendedTaskNotifier notifier, ObjectValue result) {
        notifier.success(result);
        return this.job.withStatus(org.codingmatters.poomjobs.api.types.job.Status.builder().run(org.codingmatters.poomjobs.api.types.job.Status.Run.DONE).exit(org.codingmatters.poomjobs.api.types.job.Status.Exit.SUCCESS).build());
    }

    private Job failure(ExtendedTaskNotifier notifier) {
        notifier.failure();
        return this.job.withStatus(org.codingmatters.poomjobs.api.types.job.Status.builder().run(org.codingmatters.poomjobs.api.types.job.Status.Run.DONE).exit(org.codingmatters.poomjobs.api.types.job.Status.Exit.FAILURE).build());
    }
}
