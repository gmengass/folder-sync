package io.github.gmengass.foldersync.core;

/** One file in a synced folder. */
public final class Item {
    public final String id;
    public final String name;
    public final long size;
    public final long modified;

    public Item(String id, String name, long size, long modified) {
        this.id = id;
        this.name = name;
        this.size = size;
        this.modified = modified;
    }
}
