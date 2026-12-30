package io.github.gmengass.foldersync.core;

/** The server answered, but not with success. */
public final class ApiException extends Exception {
    public final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    /** The API key is wrong or lacks a permission, so no other file will work either. */
    public boolean isAccessProblem() {
        return status == 401 || status == 403;
    }
}
