package org.hologram.messenger.model;

public final class Reaction {
    public final String emoji;
    public final long customEmojiId;
    public final int count;
    public final boolean chosen;
    public final boolean paid;

    public Reaction(String emoji, long customEmojiId, int count, boolean chosen, boolean paid) {
        this.emoji = emoji == null ? "" : emoji;
        this.customEmojiId = customEmojiId;
        this.count = count;
        this.chosen = chosen;
        this.paid = paid;
    }

    public String key() {
        return customEmojiId != 0L ? "c:" + customEmojiId : "e:" + emoji;
    }

    public String label() {
        if (!emoji.isEmpty()) return emoji;
        if (paid) return "★";
        return "✦";
    }
}
