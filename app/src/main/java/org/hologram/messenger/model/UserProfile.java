package org.hologram.messenger.model;

public final class UserProfile {
    public final long id;
    public final String firstName;
    public final String lastName;
    public final String name;
    public final String username;
    public final String editableUsername;
    public final String phoneNumber;
    public final String photoPath;
    public final int photoFileId;
    public final boolean deleted;
    public final boolean canLoadDetails;
    public final boolean bot;
    public final String presence;
    public final long lastSeen;

    public UserProfile(long id, String firstName, String lastName, String username, String editableUsername,
                       String phoneNumber, String photoPath,
                       int photoFileId, boolean deleted, boolean canLoadDetails, boolean bot, String presence, long lastSeen) {
        this.id = id;
        this.firstName = firstName;
        this.lastName = lastName;
        this.name = (firstName + " " + lastName).trim();
        this.username = username;
        this.editableUsername = editableUsername;
        this.phoneNumber = phoneNumber;
        this.photoPath = photoPath;
        this.photoFileId = photoFileId;
        this.deleted = deleted;
        this.canLoadDetails = canLoadDetails;
        this.bot = bot;
        this.presence = presence;
        this.lastSeen = lastSeen;
    }
}
