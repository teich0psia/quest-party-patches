package app.questparty.extension.teleparty;

public final class ChatMessage {
    public final String id;
    /** Empty if the sender has not chosen a name. */
    public final String nickname;
    public final String body;
    public final boolean isSystem;
    public final boolean isOwn;

    ChatMessage(String id, String nickname, String body, boolean isSystem, boolean isOwn) {
        this.id = id;
        this.nickname = nickname;
        this.body = body;
        this.isSystem = isSystem;
        this.isOwn = isOwn;
    }
}
