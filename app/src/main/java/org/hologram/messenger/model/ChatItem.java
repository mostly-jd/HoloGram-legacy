package org.hologram.messenger.model;

import android.util.SparseArray;

public class ChatItem {
    public final long id;
    public volatile long peerUserId;
    public volatile ChatSender messageSender;
    public volatile boolean hasProtectedContent;
    public int smallAvatarId;
    public String smallAvatarPath;
    public String title;
    public String lastMessage;
    public long lastMessageDate;
    private long mainOrder;
    private SparseArray<Long> folderOrders;
    public int unreadCount;
    public boolean useDefaultMuteFor = true;
    public int muteFor = 0;
    public boolean useDefaultSound = true;
    public long soundId = -1;
    public boolean isMuted;
    public boolean isSilent;
    public boolean isChannel;
    public boolean isGroup;
    public volatile boolean viewAsTopics;
    public volatile boolean isForum;
    public volatile long supergroupId;
    public volatile String peerStatus = "";
    public volatile long peerWasOnline;
    public volatile long lastReadOutboxMessageId;

    public ChatItem(long id) {
        this.id = id;
        this.title = "";
        this.lastMessage = "";
    }

    // Orders are read and written under the TDLib manager's lock.
    public long getOrder(int listId) {
        if (listId == ChatFolder.MAIN) return mainOrder;
        Long order = folderOrders == null ? null : folderOrders.get(listId);
        return order == null ? 0L : order;
    }

    public void setOrder(int listId, long order) {
        if (listId == ChatFolder.MAIN) {
            mainOrder = order;
        } else if (order != 0) {
            if (folderOrders == null) folderOrders = new SparseArray<>();
            folderOrders.put(listId, order);
        } else if (folderOrders != null) {
            folderOrders.remove(listId);
        }
    }

    public void clearOrders() {
        mainOrder = 0L;
        if (folderOrders != null) folderOrders.clear();
    }
}
