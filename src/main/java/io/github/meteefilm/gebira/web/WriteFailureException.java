package io.github.meteefilm.gebira.web;

/** Propagate through the transaction boundary before translating to the API response. */
public final class WriteFailureException extends RuntimeException {
    public WriteFailureException() { super("ไม่พบข้อมูล"); }
}
