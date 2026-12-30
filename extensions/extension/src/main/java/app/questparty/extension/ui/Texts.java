package app.questparty.extension.ui;

import java.util.Locale;

import app.questparty.extension.teleparty.Party;

/** The texts of the party screens, in Japanese and English. */
public final class Texts {

    private Texts() {
    }

    static String get(String japanese, String english) {
        return Locale.getDefault().getLanguage().equals("ja") ? japanese : english;
    }

    public static String problem(Party.Problem problem, String detail) {
        switch (problem) {
            case NO_VIDEO:
                return get("再生中の作品を確認できませんでした。もう一度再生してからお試しください。",
                        "The open video could not be identified. Start it again and retry.");
            case OTHER_SERVICE:
                return get("このパーティーは Disney+ の作品ではありません（" + detail + "）。",
                        "This party is not for Disney+ (" + detail + ").");
            case NOT_FOUND:
                return get("パーティーが見つかりませんでした。リンクが正しいか確認してください。",
                        "The party was not found. Check the link.");
            case REFUSED:
                return get("Teleparty のサーバーに断られました", "The Teleparty server refused the request")
                        + (detail == null ? "" : ": " + detail);
            default:
                return get("Teleparty に接続できませんでした。", "Could not connect to Teleparty.");
        }
    }
}
