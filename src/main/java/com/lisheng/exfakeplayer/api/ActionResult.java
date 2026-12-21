package com.lisheng.exfakeplayer.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次操作的结果反馈。瞬时的操作直接返回 SUCCESS/FAILED；
 * 需要持续多个 tick 的操作（挖掘、按住按键等）返回 STARTED，并在完成时回调。
 */
public final class ActionResult {
    public enum Status {
        SUCCESS,
        STARTED,
        FAILED,
        CANCELLED
    }

    private final Status status;
    private final String message;
    private final Map<String, Object> data;

    private ActionResult(Status status, String message, Map<String, Object> data) {
        this.status = status;
        this.message = message;
        this.data = data;
    }

    public static ActionResult success(String message) {
        return new ActionResult(Status.SUCCESS, message, Collections.<String, Object>emptyMap());
    }

    public static ActionResult success(String message, Map<String, Object> data) {
        return new ActionResult(Status.SUCCESS, message, Collections.unmodifiableMap(new LinkedHashMap<String, Object>(data)));
    }

    public static ActionResult started(String message) {
        return new ActionResult(Status.STARTED, message, Collections.<String, Object>emptyMap());
    }

    public static ActionResult started(String message, Map<String, Object> data) {
        return new ActionResult(Status.STARTED, message, Collections.unmodifiableMap(new LinkedHashMap<String, Object>(data)));
    }

    public static ActionResult failed(String message) {
        return new ActionResult(Status.FAILED, message, Collections.<String, Object>emptyMap());
    }

    public static ActionResult failed(String message, Map<String, Object> data) {
        return new ActionResult(Status.FAILED, message, Collections.unmodifiableMap(new LinkedHashMap<String, Object>(data)));
    }

    public static ActionResult cancelled(String message) {
        return new ActionResult(Status.CANCELLED, message, Collections.<String, Object>emptyMap());
    }

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }

    public boolean isStarted() {
        return status == Status.STARTED;
    }

    public boolean isOk() {
        return status == Status.SUCCESS || status == Status.STARTED;
    }

    public boolean isFailed() {
        return status == Status.FAILED;
    }

    public boolean isCancelled() {
        return status == Status.CANCELLED;
    }

    public Status status() {
        return status;
    }

    public String message() {
        return message;
    }

    public Map<String, Object> data() {
        return data;
    }

    @Override
    public String toString() {
        return status + (message == null ? "" : ": " + message);
    }
}
