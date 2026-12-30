package app.questparty.extension.teleparty;

/** Values that are kept between parties. */
public interface PartySettings {
    /** @return The identity the server gave this install, or null before the first party. */
    String permId();

    void savePermId(String permId);

    /** @return 1 to 19 characters, or an empty string. */
    String nickname();
}
