package org.codingmatters.tasks.support.jobs;

import org.codingmatters.poom.runner.exception.FailedJobTerminationException;
import org.codingmatters.poomjobs.api.types.Job;

public interface TaskProcessor<Param, Result> {

    Result process(String taskId, Param param, TaskNotifier taskNotifier, String ... arguments) throws TaskFailure;

    /**
     * Should cleanup all necessary things created during the job, et allow to send a callback in case of unterminated job.
     * @param job Job already reached max retry, or failed while being declared as non-idempotent.
     * @throws FailedJobTerminationException
     */
    void terminateFailedJob(Job job);

    class TaskFailure extends Exception {
        public TaskFailure(String message) {
            super(message);
        }

        public TaskFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }

}
