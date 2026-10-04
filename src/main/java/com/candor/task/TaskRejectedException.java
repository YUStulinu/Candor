package com.candor.task;

/**
 * A task that can never succeed as submitted — say, its CV was deleted while
 * it waited in the queue. It fails at once, without retries.
 */
public class TaskRejectedException extends RuntimeException {

    private final String code;

    public TaskRejectedException(String code, String userMessage) {
        super(userMessage);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
