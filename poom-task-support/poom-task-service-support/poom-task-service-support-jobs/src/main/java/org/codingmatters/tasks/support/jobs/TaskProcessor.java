package org.codingmatters.tasks.support.jobs;

import org.codingmatters.poomjobs.api.types.Job;

public interface TaskProcessor<Param, Result> {

    Result process(String taskId, Param param, TaskNotifier taskNotifier, String ... arguments) throws TaskFailure;

    /**
     * Should cleanup all necessary things created during the job, et allow to send a callback in case of unterminated job.
     * <p>
     * Runs on any idle runner of the same competency, not necessarily the one that died : rely on
     * stored state only. May run on a job that did almost nothing, so make it idempotent. Anything
     * thrown here is logged and swallowed, and the task is marked failed either way — a failed
     * cleanup is not retried.
     *
     * @param job      Job already reached max retry, or failed while being declared as non-idempotent.
     * @param param    the task parameters, the very ones process() was given : they tell what there is to clean up.
     * @param notifier the task log, to tell what was cleaned up. Deciding the fate of the task is
     *                 not yours : the machinery marks it failed right after you return.
     */
    void terminateFailedJob(Job job, Param param, TaskNotifier notifier);

    class TaskFailure extends Exception {
        public TaskFailure(String message) {
            super(message);
        }

        public TaskFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }

}
