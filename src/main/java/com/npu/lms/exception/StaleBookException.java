package com.npu.lms.exception;

/** The catalog entry has changed since the editor loaded its form. */
public final class StaleBookException extends RuntimeException {
    public StaleBookException() {
        super("书目信息或库存已变更，请重新打开书目核对后再保存");
    }
}
