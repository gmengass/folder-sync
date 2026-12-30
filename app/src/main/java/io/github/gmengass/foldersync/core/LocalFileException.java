package io.github.gmengass.foldersync.core;

import java.io.IOException;

/** A file on the phone couldn't be read, or changed while being read. The network is fine. */
public final class LocalFileException extends IOException {
    public LocalFileException(String message, Throwable cause) {
        super(message, cause);
    }
}
