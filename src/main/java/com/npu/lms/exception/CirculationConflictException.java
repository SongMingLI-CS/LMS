package com.npu.lms.exception;

/** Expected conflicts only. Messages are safe to show to the operator. */
public final class CirculationConflictException extends RuntimeException {
    public CirculationConflictException(String message) {
        super(message);
    }
}
