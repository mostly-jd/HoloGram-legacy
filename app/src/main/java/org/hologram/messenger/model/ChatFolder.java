package org.hologram.messenger.model;

public final class ChatFolder {
    public static final int MAIN = 0;
    public static final int ARCHIVE = -1;

    public final int id;
    public final String name;

    public ChatFolder(int id, String name) {
        this.id = id;
        this.name = name;
    }
}
