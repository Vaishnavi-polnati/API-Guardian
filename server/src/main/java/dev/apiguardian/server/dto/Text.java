package dev.apiguardian.server.dto;

/** PostgreSQL cannot store NUL, so it is refused at the door. */
final class Text {

    static final String NO_NUL = "[^\\x00]*";
    static final String NUL_MESSAGE = "must not contain the NUL character";

    private Text() {
    }
}
